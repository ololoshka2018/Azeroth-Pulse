package ru.ivan.azerothpulse;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class TalentGuidesTest {
    private static final String GUIDE = "https://www.wowhead.com/forever/guide/classes/rogue/combat/talent-builds-pve-dps";
    private static final String FIRST = "rogue/vkndmh00530320201-3200132202012321551_t0";
    private static final String SECOND = "rogue/vkndmh005303002-3203030202012221451-005_t0";

    private JSONObject data() throws Exception {
        try (java.io.InputStream input = getClass().getResourceAsStream("/wowhead-rogue-layout.json")) {
            JSONObject raw = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            for (java.util.Iterator<String> branches = raw.getJSONObject("talents").keys(); branches.hasNext();) {
                String branch = branches.next();
                JSONObject talents = raw.getJSONObject("talents").getJSONObject(branch);
                for (java.util.Iterator<String> ids = talents.keys(); ids.hasNext();) {
                    String id = ids.next();
                    JSONObject node = talents.getJSONObject(id);
                    node.put("nameEnus", node.getString("name")).put("name", "Русский талант " + id);
                }
            }
            return TalentGuides.data("WH.setPageData(\"wow.talentCalcClassic.classicplus.data\"," + raw + ");");
        }
    }

    private JSONObject seed() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(Paths.get("src/main/assets/ui/talents-data.json")), StandardCharsets.UTF_8))
            .getJSONObject("classes").getJSONObject("Rogue");
    }

    private String page(String content) {
        return "<link rel='canonical' href='" + GUIDE + "'><script>WH.markup.printHtml("
            + JSONObject.quote(content) + ", \"guide-body\", {});</script>";
    }

    private JSONObject refresh(String html, JSONObject previous) throws Exception {
        JSONObject seed = seed().put("wowheadGuides", new JSONArray().put(GUIDE));
        String script = "WH.setPageData(\"wow.talentCalcClassic.classicplus.data\"," + data() + ");";
        return TalentCatalog.refresh("Rogue", seed, seed.getString("version"), previous,
            url -> url.equals(TalentGuides.DATA) ? script : html);
    }

    @Test public void importsPublishedBuildAndExcludesComments() throws Exception {
        List<JSONObject> builds = TalentGuides.wowhead(page("[h2]Best PvE Dungeon and Raid Build[/h2][talent=" + FIRST + "]")
            + "<div class='comment'>[talent=" + SECOND + "]</div>", GUIDE, "rogue", data(), seed().getJSONArray("trees"));
        assertEquals(2, builds.size());
        assertEquals("raid", builds.get(0).getString("goal"));
        assertEquals("dungeons", builds.get(1).getString("goal"));
        assertFalse(builds.get(0).has("order"));
    }

    @Test public void keepsRaidContextThroughSubheadingsAndReplacesAllocation() throws Exception {
        String content = "[h2]Best Raid Build[/h2][h3]Which build should you pick?[/h3][talent=";
        JSONObject before = refresh(page(content + FIRST + "]"), seed());
        JSONObject after = refresh(page(content + SECOND + "]"), before);
        JSONObject old = before.getJSONArray("builds").getJSONObject(0);
        JSONObject next = after.getJSONArray("builds").getJSONObject(0);
        assertEquals(old.getString("sourceKey"), next.getString("sourceKey"));
        assertNotEquals(old.getJSONObject("ranks").toString(), next.getJSONObject("ranks").toString());
        assertEquals("wowhead", next.getString("source"));
        assertFalse(next.has("cached"));
    }

    @Test public void unavailableGuideKeepsOnlyVerifiedWowheadCache() throws Exception {
        JSONObject before = refresh(page("[h2]Best Raid Build[/h2][talent=" + FIRST + "]"), seed());
        JSONObject after = refresh("<html>Source unavailable</html>", before);
        assertTrue(after.getBoolean("partial"));
        assertTrue(after.getJSONArray("builds").getJSONObject(0).getBoolean("cached"));
        assertEquals(before.getJSONArray("builds").getJSONObject(0).getString("checked"),
            after.getJSONArray("builds").getJSONObject(0).getString("checked"));
        JSONObject obsolete = new JSONObject(before.toString());
        obsolete.getJSONArray("builds").getJSONObject(0).put("source", "mob");
        assertThrows(java.io.IOException.class, () -> refresh("<html>Source unavailable</html>", obsolete));
    }

    @Test public void rejectsOtherEditionsAndUnknownHashes() throws Exception {
        assertThrows(java.io.IOException.class, () -> TalentGuides.wowhead(page("[h2]Raid Build[/h2][talent=" + FIRST + "]"),
            GUIDE.replace("/forever/", "/classic/"), "rogue", data(), seed().getJSONArray("trees")));
        assertThrows(java.io.IOException.class, () -> refresh(page("[h2]Raid Build[/h2][talent=rogue/vunknown55555555555]"), new JSONObject().put("builds", new JSONArray())));
    }

    @Test public void parsesLongGuideWithoutRegexStackOverflow() throws Exception {
        String text = "guide text ".repeat(20000) + "[h2]PvP Build[/h2][talent=" + FIRST + "]";
        assertEquals(1, TalentGuides.wowhead(page(text), GUIDE, "rogue", data(), seed().getJSONArray("trees")).size());
    }
}
