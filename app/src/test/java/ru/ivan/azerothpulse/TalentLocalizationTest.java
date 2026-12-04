package ru.ivan.azerothpulse;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class TalentLocalizationTest {
    private JSONObject talent() throws Exception {
        String text;
        try (java.io.InputStream input = getClass().getResourceAsStream("/wowhead-ru-elemental-weapons.json")) {
            text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        JSONObject data = TalentGuides.data("WH.setPageData(\"wow.talentCalcClassic.classicplus.data\"," + text + ");");
        return data.getJSONObject("talents").getJSONObject("263").getJSONObject("104750");
    }

    @Test public void keepsEnglishIdentityAndRussianDisplayName() throws Exception {
        JSONObject node = talent();
        assertEquals("Elemental Weapons", node.getString("name"));
        assertEquals("Оружие стихий", node.getString("localizedName"));
        assertEquals("ru", node.getString("locale"));
    }

    @Test public void usesOfficialDescriptionsForEveryRankInsteadOfCachedTranslation() throws Exception {
        JSONObject node = talent();
        JSONArray source = new JSONArray();
        for (int i = 1; i <= 3; i++) source.put(node.getJSONObject("descriptions").getString("" + i));
        JSONObject input = new JSONObject().put("locale", "ru").put("desc", source);
        JSONArray original = TalentCatalog.effects(input, null, 3);
        JSONObject cached = new JSONObject().put("effects", new JSONArray(original.toString()));
        cached.getJSONArray("effects").getJSONObject(2).put("text", "Рокбитера Виндфури Фростбранда");
        JSONArray effects = TalentCatalog.effects(input, cached, 3);
        for (int i = 0; i < 3; i++) {
            JSONObject effect = effects.getJSONObject(i);
            assertEquals(source.getString(i), effect.getString("text"));
            assertEquals("ru", effect.getString("lang"));
            assertEquals("wowhead-ru", effect.getString("source"));
        }
        assertTrue(effects.getJSONObject(2).getString("text").contains("Оружия камнедробителя"));
        assertTrue(effects.getJSONObject(2).getString("text").contains("на 20%"));
    }

    @Test public void rendersPluralFormsAndRemovesTooltipMarkup() {
        for (String[] row : new String[][]{{"1", "метр"}, {"3", "метра"}, {"6", "метров"}, {"11", "метров"}, {"21", "метр"}}) {
            assertEquals(row[0] + " " + row[1] + ".", TalentGuides.description(row[0]
                + " <!--singular:метр:метра:метров-->метра:метров<!--singular-->."));
        }
        assertEquals("Эффект – 20%.", TalentGuides.description("<b>Эффект</b> &ndash; <!--value-->20%."));
    }

    @Test public void marksDescriptionsNotYetLocalizedByWowheadAsEnglish() throws Exception {
        JSONObject input = new JSONObject().put("locale", "ru").put("desc", new JSONArray().put("Increases Frostbolt range by 10%."));
        JSONObject effect = TalentCatalog.effects(input, null, 1).getJSONObject(0);
        assertEquals("en", effect.getString("lang"));
        assertEquals("Increases Frostbolt range by 10%.", effect.getString("text"));
    }
}
