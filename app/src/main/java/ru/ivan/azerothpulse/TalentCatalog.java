package ru.ivan.azerothpulse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Combines public build lists with the current rules for a single class. */
final class TalentCatalog {
    interface Download { String get(String address) throws Exception; }

    private TalentCatalog() {}

    static JSONObject refresh(String name, JSONObject seed, String seedVersion, JSONObject previous,
            Download download) throws Exception {
        if (!TalentStats.isClass(name)) throw new IOException("Unknown class");
        String slug = name.toLowerCase(Locale.ROOT);
        JSONObject guideData = TalentGuides.data(download.get(TalentGuides.DATA));
        String version = guideData.getString("hashVersion");
        Tree tree = new Tree(name, TalentGuides.treeData(name, guideData, seed.getJSONArray("trees")), seed);
        JSONArray guides = seed.getJSONArray("wowheadGuides");
        Map<String, JSONObject> merged = new LinkedHashMap<>();
        boolean partial = false;
        for (int i = 0; i < guides.length(); i++) {
            String url = guides.getString(i);
            try {
                List<JSONObject> candidates = TalentGuides.wowhead(download.get(url), url, slug, guideData, tree.trees);
                int accepted = 0;
                for (JSONObject candidate : candidates) {
                    JSONObject ranks = candidate.optJSONObject("ranks");
                    JSONArray order = candidate.optJSONArray("order");
                    if (order != null) {
                        JSONObject ordered = tree.countOrder(order);
                        if (ordered == null || !signature(ranks).equals(signature(ordered))) continue;
                    }
                    JSONArray split = tree.split(ranks);
                    if (split == null) continue;
                    JSONObject spec = tree.dominant(split);
                    String goal = candidate.getString("goal");
                    String label = candidate.optString("title");
                    String title = spec.getString("label") + " · " + goalLabel(goal)
                        + (label.isEmpty() ? "" : " · " + label.substring(0, Math.min(70, label.length())));
                    JSONObject entry = new JSONObject(candidate.toString()).put("source", "wowhead")
                        .put("title", title).put("role", goalLabel(goal)).put("split", split)
                        .put("checked", Instant.now().toString());
                    merged.put(key(entry), entry);
                    accepted++;
                }
                if (accepted == 0) throw new IOException("No valid current Wowhead builds");
            } catch (Exception unavailable) {
                partial = true;
                JSONArray previousBuilds = previous.optJSONArray("builds");
                if (previousBuilds == null) continue;
                for (int j = 0; j < previousBuilds.length(); j++) {
                    JSONObject old = previousBuilds.getJSONObject(j);
                    if (!"wowhead".equals(old.optString("source")) || !url.equals(old.optString("sourceUrl"))) continue;
                    JSONObject ranks = old.optJSONObject("ranks");
                    JSONArray split = tree.split(ranks);
                    if (split != null && (old.optJSONArray("order") == null || tree.countOrder(old.getJSONArray("order")) != null)) {
                        JSONObject cached = new JSONObject(old.toString()).put("split", split).put("cached", true);
                        merged.put(key(cached), cached);
                    }
                }
            }
        }
        if (merged.isEmpty()) throw new IOException("No Wowhead builds available for this tree");
        return new JSONObject().put("version", version).put("checked", Instant.now().toString())
            .put("treeChecked", Instant.now().toString()).put("provider", "wowhead").put("textLocale", "ru")
            .put("partial", partial).put("trees", tree.trees).put("builds", new JSONArray(merged.values()));
    }

    private static String goalLabel(String goal) {
        switch (goal) {
            case "leveling": return "Прокачка";
            case "dungeons": return "Подземелья";
            case "raid": return "Рейды";
            default: return "PvP";
        }
    }

    private static String key(JSONObject build) {
        return build.optString("source") + "|" + build.optString("sourceKey") + "|" + build.optString("goal");
    }

    private static String signature(JSONObject ranks) {
        List<String> ids = new ArrayList<>();
        ranks.keys().forEachRemaining(ids::add);
        Collections.sort(ids);
        StringBuilder result = new StringBuilder();
        for (String id : ids) result.append('|').append(id).append(':').append(ranks.optInt(id));
        return result.toString();
    }

    static JSONArray effects(JSONObject talent, JSONObject known, int max) throws Exception {
        JSONArray source = talent.optJSONArray("desc");
        if (source == null) return null;
        JSONArray localized = known == null ? null : known.optJSONArray("effects");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        JSONArray result = new JSONArray();
        boolean hasDescription = false;
        for (int i = 0; i < max && i < source.length(); i++) {
            String text = source.optString(i, "").replace("\r\n", "\n").trim();
            if (source.isNull(i) || text.isEmpty() || text.length() > 1800) {
                result.put(JSONObject.NULL);
                continue;
            }
            hasDescription = true;
            if ("ru".equals(talent.optString("locale"))) {
                text = TalentGuides.description(text);
                if (text.isEmpty()) { result.put(JSONObject.NULL); continue; }
            }
            JSONObject translation = localized == null ? null : localized.optJSONObject(i);
            StringBuilder fingerprint = new StringBuilder(64);
            for (byte value : digest.digest(text.getBytes(StandardCharsets.UTF_8))) {
                fingerprint.append(Character.forDigit((value & 0xff) >>> 4, 16));
                fingerprint.append(Character.forDigit(value & 0x0f, 16));
            }
            if ("ru".equals(talent.optString("locale"))) {
                // Wowhead can leave individual new descriptions in English; never machine-translate them.
                String lang = java.util.regex.Pattern.compile("[А-Яа-яЁё]").matcher(text).find() ? "ru" : "en";
                result.put(new JSONObject().put("text", text).put("lang", lang)
                    .put("source", "wowhead-ru").put("fingerprint", fingerprint.toString()));
            } else if (translation != null && fingerprint.toString().equals(translation.optString("fingerprint"))) {
                result.put(new JSONObject().put("text", translation.getString("text")).put("lang", translation.optString("lang", "ru")).put("fingerprint", fingerprint.toString()));
            } else {
                result.put(new JSONObject().put("text", text).put("lang", "en").put("fingerprint", fingerprint.toString()));
            }
        }
        return hasDescription ? result : null;
    }

    private static final class Tree {
        final JSONArray trees = new JSONArray();
        final Map<Integer, Node> nodes = new LinkedHashMap<>();
        final List<Node> ordered = new ArrayList<>();

        Tree(String name, JSONObject raw, JSONObject seed) throws Exception {
            JSONObject playerClass = raw.getJSONObject("class");
            JSONArray specs = playerClass.getJSONArray("specs");
            if (!name.equals(playerClass.getString("name")) || specs.length() != 3) throw new IOException("Wrong class tree");
            JSONArray existingTrees = seed.getJSONArray("trees");
            Map<String, JSONObject> existingSpecs = new HashMap<>();
            Map<Integer, JSONObject> existingNodes = new HashMap<>();
            for (int i = 0; i < existingTrees.length(); i++) {
                JSONObject spec = existingTrees.getJSONObject(i);
                existingSpecs.put(spec.getString("en"), spec);
                JSONArray old = spec.getJSONArray("nodes");
                for (int j = 0; j < old.length(); j++) existingNodes.put(old.getJSONObject(j).getInt("id"), old.getJSONObject(j));
            }
            for (int i = 0; i < 3; i++) {
                JSONObject spec = specs.getJSONObject(i);
                String en = spec.getString("name");
                JSONObject knownSpec = existingSpecs.get(en);
                JSONArray incoming = spec.getJSONArray("talents");
                if (en.isEmpty() || en.length() > 60 || incoming.length() < 8 || incoming.length() > 40) {
                    throw new IOException("Unexpected talent branch");
                }
                JSONArray output = new JSONArray();
                Set<Integer> cells = new HashSet<>();
                for (int j = 0; j < incoming.length(); j++) {
                    JSONObject talent = incoming.getJSONObject(j);
                    Node node = new Node(i, talent);
                    if (!cells.add(node.row * 4 + node.col) || nodes.put(node.id, node) != null) throw new IOException("Duplicate talent");
                    JSONObject known = existingNodes.get(node.id);
                    String english = talent.getString("name");
                    if (english.isEmpty() || english.length() > 100) throw new IOException("Unexpected talent name");
                    JSONObject item = new JSONObject().put("id", node.id).put("name", english).put("en", english)
                        .put("row", node.row).put("col", node.col).put("max", node.max);
                    if (known != null && english.equals(known.optString("en"))) {
                        item.put("name", known.getString("name")).put("icon", known.opt("icon"));
                        if (known.has("extraIcon")) item.put("extraIcon", known.getInt("extraIcon"));
                    }
                    if ("ru".equals(talent.optString("locale"))) item.put("name", talent.getString("localizedName"));
                    item.put("effects", effects(talent, known, node.max));
                    if (node.req != 0) item.put("req", node.req);
                    output.put(item);
                }
                trees.put(new JSONObject().put("label", knownSpec == null ? en : knownSpec.getString("label"))
                    .put("en", en).put("nodes", output));
            }
            for (Node node : nodes.values()) {
                if (node.req != 0 && (!nodes.containsKey(node.req) || node.req == node.id)) throw new IOException("Missing prerequisite");
                ordered.add(node);
            }
            ordered.sort(Comparator.comparingInt(node -> node.row));
        }

        JSONObject dominant(JSONArray split) throws Exception {
            int best = 0;
            for (int i = 1; i < 3; i++) if (split.getInt(i) > split.getInt(best)) best = i;
            return trees.getJSONObject(best);
        }

        JSONObject countOrder(JSONArray order) throws Exception {
            if (order.length() != 51) return null;
            Map<Integer, Integer> spent = new HashMap<>();
            for (int i = 0; i < order.length(); i++) {
                Node node = nodes.get(order.getInt(i));
                if (!canSpend(node, spent)) return null;
                spent.put(node.id, spent.getOrDefault(node.id, 0) + 1);
            }
            Map<String, Integer> result = new HashMap<>();
            for (Map.Entry<Integer, Integer> entry : spent.entrySet()) result.put(entry.getKey().toString(), entry.getValue());
            return new JSONObject(result);
        }

        JSONArray split(JSONObject ranks) throws Exception {
            if (ranks == null) return null;
            Map<Integer, Integer> targets = new HashMap<>();
            int total = 0;
            java.util.Iterator<String> keys = ranks.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                Node node = nodes.get(Integer.parseInt(id));
                int rank = ranks.getInt(id);
                if (node == null || rank <= 0 || rank > node.max) return null;
                total += rank;
                targets.put(node.id, rank);
            }
            if (total != 51) return null;
            Map<Integer, Integer> spent = new HashMap<>();
            int[] split = new int[3];
            while (total > 0) {
                int before = total;
                for (Node node : ordered) {
                    int target = targets.getOrDefault(node.id, 0);
                    if (target > spent.getOrDefault(node.id, 0) && canSpend(node, spent)) {
                        spent.put(node.id, target);
                        split[node.branch] += target;
                        total -= target;
                    }
                }
                if (total == before) return null;
            }
            return new JSONArray().put(split[0]).put(split[1]).put(split[2]);
        }

        private boolean canSpend(Node node, Map<Integer, Integer> spent) {
            if (node == null || spent.getOrDefault(node.id, 0) >= node.max
                    || (node.req != 0 && spent.getOrDefault(node.req, 0) < nodes.get(node.req).max)) return false;
            int prior = 0;
            for (Map.Entry<Integer, Integer> entry : spent.entrySet()) {
                Node used = nodes.get(entry.getKey());
                if (used.branch == node.branch && used.row < node.row) prior += entry.getValue();
            }
            return prior >= node.row * 5;
        }
    }

    private static final class Node {
        final int id, branch, row, col, max, req;

        Node(int branch, JSONObject data) throws Exception {
            this.branch = branch;
            id = data.getInt("id");
            row = data.getInt("row");
            col = data.getInt("col");
            max = data.getInt("maxRanks");
            req = data.optInt("prereq");
            if (id <= 0 || row < 0 || row > 10 || col < 0 || col > 3 || max < 1 || max > 9) {
                throw new IOException("Unsupported talent node");
            }
        }
    }
}
