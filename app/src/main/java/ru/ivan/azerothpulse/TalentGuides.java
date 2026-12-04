package ru.ivan.azerothpulse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.jsoup.Jsoup;

/** Reads only Wowhead's published guide allocations, excluding user comments. */
final class TalentGuides {
    static final String DATA = "https://nether.wowhead.com/forever/ru/data/talents-classic?dv=34";
    private static final Pattern BODY = Pattern.compile("WH\\.markup\\.printHtml\\(\\s*\"");
    private static final Pattern TOKEN = Pattern.compile("\\[(h[23]|tab|/tab|talent)(?:[ =]([^\\]]*))?\\]([^\\[]*)", Pattern.CASE_INSENSITIVE);
    private static final String MIN = "abcdefghjkmnpqrstvwzxyilou468-~!";
    private static final String MAX = "ABCDEFGHJKMNPQRSTVWZXYILOU579_^.";

    private TalentGuides() {}

    static JSONObject data(String script) throws Exception {
        String marker = "WH.setPageData(\"wow.talentCalcClassic.classicplus.data\",";
        int start = script.indexOf(marker);
        if (start < 0) throw new IOException("Wowhead Forever talent data missing");
        JSONObject result = (JSONObject) new JSONTokener(script.substring(start + marker.length())).nextValue();
        result.getJSONObject("talents");
        result.getJSONObject("hashLayouts");
        result.getString("hashVersion");
        // Historical allocations use English names even in the Russian database.
        JSONObject branches = result.getJSONObject("talents");
        for (java.util.Iterator<String> branchIds = branches.keys(); branchIds.hasNext();) {
            String branch = branchIds.next();
            JSONObject talents = branches.getJSONObject(branch);
            for (java.util.Iterator<String> talentIds = talents.keys(); talentIds.hasNext();) {
                String id = talentIds.next();
                JSONObject talent = talents.getJSONObject(id);
                String english = talent.optString("nameEnus");
                if (!english.isEmpty()) {
                    talent.put("localizedName", talent.getString("name")).put("name", english).put("locale", "ru");
                }
            }
        }
        return result;
    }

    static List<JSONObject> wowhead(String html, String url, String slug, JSONObject data, JSONArray trees) throws Exception {
        Matcher body = BODY.matcher(html);
        if (!body.find()) throw new IOException("Wowhead guide body missing");
        JSONTokener content = new JSONTokener(html.substring(body.end() - 1));
        String text = (String) content.nextValue();
        if (content.nextClean() != ',' || !"guide-body".equals(content.nextValue())) throw new IOException("Wrong guide content");
        if (!html.contains("/forever/") || !url.startsWith("https://www.wowhead.com/forever/guide/classes/" + slug + "/")) {
            throw new IOException("Wrong Wowhead edition or class");
        }
        String updated = Jsoup.parse(html).select(".guide-content-byline-changed .date-tip").text().trim();
        String section = "", tab = "";
        int sectionIndex = 0, variant = 0;
        boolean leveling = url.contains("leveling");
        List<JSONObject> result = new ArrayList<>();
        Matcher tokens = TOKEN.matcher(text);
        while (tokens.find()) {
            String tag = tokens.group(1).toLowerCase(java.util.Locale.ROOT);
            if (tag.startsWith("h")) {
                String heading = tokens.group(3).trim();
                if (tag.equals("h2") || heading.matches("(?i).*\\b(raid|dungeon|pvp)\\b.*")) section = heading;
                tab = "";
                sectionIndex++;
                variant = 0;
                continue;
            }
            if (tag.equals("tab")) {
                Matcher label = Pattern.compile("name=(?:\"([^\"]+)\"|([^ ]+))").matcher(tokens.group(2) == null ? "" : tokens.group(2));
                tab = label.find() ? (label.group(1) == null ? label.group(2) : label.group(1)) : "";
                continue;
            }
            if (tag.equals("/tab")) { tab = ""; continue; }
            String value = tokens.group(2).split("\\s", 2)[0];
            String[] link = value.split("/", 3);
            if (link.length < 2 || !slug.equals(link[0])) continue;
            JSONObject allocation;
            try { allocation = decode(link[1], link.length == 3 ? link[2] : "", slug, data, trees); }
            catch (IOException invalid) { continue; }
            variant++;
            String lower = section.toLowerCase(java.util.Locale.ROOT);
            List<String> goals = new ArrayList<>();
            if (leveling) goals.add("leveling");
            else if (lower.contains("pvp")) goals.add("pvp");
            else {
                if (lower.contains("raid")) goals.add("raid");
                if (lower.contains("dungeon") || lower.contains("tank")) goals.add("dungeons");
            }
            for (String goal : goals) {
                JSONObject build = new JSONObject(allocation.toString()).put("goal", goal).put("title", tab)
                    .put("sourceKey", url.substring(url.indexOf("/classes/") + 9) + "#" + sectionIndex + "." + variant)
                    .put("sourceUrl", url).put("sourceUpdated", updated)
                    .put("calculatorUrl", "https://www.wowhead.com/forever/talent-calc/" + value);
                if (!goal.equals("leveling")) build.remove("order");
                result.add(build);
            }
        }
        if (result.isEmpty()) throw new IOException("No recognizable Wowhead builds");
        return result;
    }

    static String description(String html) {
        // The Russian database embeds all three plural forms; choose the one for the preceding count.
        Matcher words = Pattern.compile("<!--singular:([^>]+)-->(.*?)<!--singular-->").matcher(html);
        StringBuffer result = new StringBuffer();
        while (words.find()) {
            String[] forms = words.group(1).split(":", -1);
            Matcher count = Pattern.compile("(\\d+)\\s*$").matcher(html.substring(0, words.start()));
            String replacement = words.group(2);
            if (forms.length == 3 && count.find()) {
                int value = Integer.parseInt(count.group(1)) % 100;
                int form = value >= 11 && value <= 14 ? 2 : value % 10 == 1 ? 0 : value % 10 >= 2 && value % 10 <= 4 ? 1 : 2;
                replacement = forms[form];
            }
            words.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        words.appendTail(result);
        return Jsoup.parseBodyFragment(result.toString()).text().trim();
    }

    static JSONObject treeData(String name, JSONObject data, JSONArray trees) throws Exception {
        JSONArray specs = new JSONArray();
        for (int i = 0; i < trees.length(); i++) {
            JSONObject tree = trees.getJSONObject(i);
            JSONArray talents = new JSONArray();
            for (JSONObject node : current(data, tree, name.toLowerCase(java.util.Locale.ROOT))) {
                int max = node.getJSONArray("ranks").length();
                JSONArray descriptions = new JSONArray();
                for (int rank = 1; rank <= max; rank++) descriptions.put(node.getJSONObject("descriptions").optString(String.valueOf(rank)));
                JSONArray requires = node.optJSONArray("requires");
                if (requires != null && requires.length() > 1) throw new IOException("Unsupported talent prerequisites");
                JSONObject talent = new JSONObject().put("id", node.getInt("id")).put("name", node.getString("name"))
                    .put("row", node.getInt("row")).put("col", node.getInt("col")).put("maxRanks", max).put("desc", descriptions);
                if ("ru".equals(node.optString("locale"))) {
                    talent.put("localizedName", node.getString("localizedName")).put("locale", "ru");
                }
                if (requires != null && requires.length() == 1) {
                    JSONObject req = requires.getJSONObject(0);
                    talent.put("prereq", req.getInt("id"));
                }
                talents.put(talent);
            }
            specs.put(new JSONObject().put("name", tree.getString("en")).put("talents", talents));
        }
        return new JSONObject().put("class", new JSONObject().put("name", name).put("specs", specs));
    }

    private static List<JSONObject> current(JSONObject data, JSONObject tree, String slug) throws Exception {
        String spec = Character.toUpperCase(slug.charAt(0)) + slug.substring(1) + tree.getString("en").replace(" ", "");
        JSONObject all = data.getJSONObject("trees");
        switch (spec) {
            case "PaladinRetribution": spec = "PaladinCombat"; break;
            case "ShamanElemental": spec = "ShamanElementalCombat"; break;
            case "WarlockAffliction": spec = "WarlockCurses"; break;
            case "WarlockDemonology": spec = "WarlockSummoning"; break;
            default: break;
        }
        String id = null;
        for (java.util.Iterator<String> keys = all.keys(); keys.hasNext();) {
            String key = keys.next();
            if (all.getJSONObject(key).getString("description").equals(spec)) { id = key; break; }
        }
        if (id == null) throw new IOException("Wowhead branch missing");
        JSONObject talents = data.getJSONObject("talents").getJSONObject(id);
        List<JSONObject> nodes = new ArrayList<>();
        for (java.util.Iterator<String> keys = talents.keys(); keys.hasNext();) nodes.add(talents.getJSONObject(keys.next()));
        nodes.sort(Comparator.comparingInt(node -> node.optInt("row") * 4 + node.optInt("col")));
        return nodes;
    }

    private static JSONObject decode(String hash, String orderCode, String slug, JSONObject data, JSONArray trees) throws Exception {
        String version = data.getString("hashVersion");
        JSONObject historical = data.getJSONObject("hashLayouts");
        if (!hash.startsWith(version)) {
            version = null;
            for (java.util.Iterator<String> keys = historical.keys(); keys.hasNext();) {
                String key = keys.next();
                if (hash.startsWith(key) && (version == null || key.length() > version.length())) version = key;
            }
        }
        if (version == null) throw new IOException("Unknown Wowhead talent encoding");
        String[] groups = hash.substring(version.length()).split("_", 2)[0].split("-", -1);
        if (groups.length > 3) throw new IOException("Invalid Wowhead build");
        JSONArray alternatives = historical.optJSONArray(version);
        if (alternatives == null) alternatives = new JSONArray().put(JSONObject.NULL);
        // Wowhead publishes an explicit layout hint when an old hash is ambiguous.
        int hint = data.optJSONObject("hashLayoutHints") == null ? -1
            : data.getJSONObject("hashLayoutHints").optInt(slug + "/" + hash.split("_", 2)[0], -1);
        for (int attempt = 0; attempt < alternatives.length(); attempt++) {
            int index = hint >= 0 && hint < alternatives.length() ? (attempt == 0 ? hint : attempt <= hint ? attempt - 1 : attempt) : attempt;
            JSONObject old = alternatives.optJSONObject(index);
            JSONObject ranks = new JSONObject();
            JSONArray slots = new JSONArray();
            boolean valid = true;
            for (int branch = 0; branch < 3; branch++) {
                JSONObject tree = trees.getJSONObject(branch);
                List<JSONObject> now = current(data, tree, slug);
                String specId = now.isEmpty() ? "" : findSpec(data, now.get(0).getInt("id"));
                JSONArray layout = old == null ? null : old.optJSONArray(specId);
                String group = branch < groups.length ? groups[branch] : "";
                if (!group.matches("[0-9]*") || group.length() > (layout == null ? now.size() : layout.length())) { valid = false; break; }
                Map<String, JSONObject> names = new HashMap<>();
                for (JSONObject node : now) names.put(node.getString("name"), node);
                JSONArray branchSlots = new JSONArray();
                int count = layout == null ? now.size() : layout.length();
                int[] picked = new int[count];
                for (int slot = 0; slot < count; slot++) {
                    JSONArray former = layout == null ? null : layout.getJSONArray(slot);
                    JSONObject node = former == null ? now.get(slot) : names.get(former.getString(4));
                    if (node == null && former != null) {
                        for (JSONObject candidate : now) {
                            if (candidate.optInt("row") == former.getInt(0) && candidate.optInt("col") == former.getInt(1)
                                    && candidate.getJSONArray("ranks").optInt(0) == former.getInt(3)) node = candidate;
                        }
                    }
                    int rank = slot < group.length() ? group.charAt(slot) - '0' : 0;
                    int maximum = former == null ? now.get(slot).getJSONArray("ranks").length() : former.getInt(2);
                    if (rank > maximum || (rank > 0 && (node == null || rank > node.getJSONArray("ranks").length()))) valid = false;
                    if (former != null && rank > 0) {
                        int prior = 0;
                        for (int j = 0; j < slot; j++) if (layout.getJSONArray(j).getInt(0) < former.getInt(0)) prior += picked[j];
                        if (prior < former.getInt(5)) valid = false;
                        JSONArray requirements = former.getJSONArray(6);
                        for (int j = 0; j < requirements.length(); j++) {
                            JSONArray req = requirements.getJSONArray(j);
                            if (req.getInt(0) >= slot || picked[req.getInt(0)] < req.getInt(1)) valid = false;
                        }
                    }
                    picked[slot] = rank;
                    branchSlots.put(new JSONObject().put("id", node == null ? 0 : node.getInt("id")).put("max", maximum));
                    if (rank > 0 && node != null) ranks.put(String.valueOf(node.getInt("id")), rank);
                }
                slots.put(branchSlots);
            }
            if (!valid) continue;
            JSONObject result = new JSONObject().put("ranks", ranks);
            if (!orderCode.isEmpty()) {
                JSONArray order = new JSONArray();
                int branch = -1;
                for (char c : orderCode.toCharArray()) {
                    if (c >= '0' && c <= '2') { branch = c - '0'; continue; }
                    int slot = MIN.indexOf(c), repeat = 1;
                    if (slot < 0) { slot = MAX.indexOf(c); repeat = -1; }
                    if (branch < 0 || slot < 0 || slot >= slots.getJSONArray(branch).length()) throw new IOException("Invalid Wowhead talent order");
                    JSONObject point = slots.getJSONArray(branch).getJSONObject(slot);
                    if (repeat < 0) repeat = point.getInt("max");
                    for (int n = 0; n < repeat; n++) order.put(point.getInt("id"));
                }
                if (order.length() == 51) result.put("order", order);
            }
            return result;
        }
        throw new IOException("Wowhead talent layout no longer matches");
    }

    private static String findSpec(JSONObject data, int talentId) throws Exception {
        JSONObject talents = data.getJSONObject("talents");
        for (java.util.Iterator<String> keys = talents.keys(); keys.hasNext();) {
            String id = keys.next();
            if (talents.getJSONObject(id).has(String.valueOf(talentId))) return id;
        }
        throw new IOException("Wowhead talent missing");
    }
}
