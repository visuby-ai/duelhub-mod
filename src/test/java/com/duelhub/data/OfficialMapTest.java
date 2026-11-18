package com.duelhub.data;

import com.duelhub.CardDbTest;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The Sun God Ra deck from YGOPRODeck: 9 cards EDOPro only has as pre-release cards. */
public class OfficialMapTest {
    private static final Set<Integer> SUN = Set.of(82951145, 45430558, 18446859, 81839663, 85804398, 58406693, 79654215, 43266500, 64740385);

    @Test
    void matchesPreReleaseCards() throws Exception {
        Path info = Path.of("D:/duel/duel-hub/data/ygoprodeck/cardinfo.json");
        Assumptions.assumeTrue(Files.exists(info), "no cardinfo.json");
        CardDb db = CardDb.load(CardDbTest.dataDir());
        List<OfficialMap.Official> off = new ArrayList<>();
        for (JsonElement el : new Gson().fromJson(Files.readString(info), JsonObject.class).getAsJsonArray("data")) {
            JsonObject o = el.getAsJsonObject();
            if (!SUN.contains(o.get("id").getAsInt())) continue;
            off.add(new OfficialMap.Official(o.get("id").getAsInt(), o.get("name").getAsString(), o.get("type").getAsString(),
                    o.has("atk") ? o.get("atk").getAsInt() : null, o.has("def") ? o.get("def").getAsInt() : null, o.has("level") ? o.get("level").getAsInt() : null));
        }
        assertEquals(9, off.size());
        Map<Integer, Integer> m = OfficialMap.match(off, db);
        assertEquals(SUN, m.keySet(), "all 9 matched");
        for (int e : m.values()) assertTrue(e >= 100000000 && db.has(e));

        Path dir = Files.createTempDirectory("offmap");
        Map<Integer, String> names = new java.util.HashMap<>();
        for (var o : off) names.put(o.id(), o.name());
        OfficialMap.save(dir, db, m, names);
        for (int code : SUN) {
            int e = db.toEngine(code);
            assertNotEquals(code, e);
            assertEquals(code, db.get(e).officialCode);
            assertEquals(code, db.get(e).art());
            assertEquals(names.get(code), db.get(e).name);
        }
        // a deck with official passcodes imports into engine codes
        StringBuilder ydk = new StringBuilder("#main\n");
        for (int c : SUN) ydk.append(c).append('\n');
        DeckStore.Imported im = DeckStore.parse(ydk.toString(), db);
        assertTrue(im.unknown().isEmpty(), "unknown: " + im.unknown());
        // and the saved file is read back by a fresh load
        assertEquals(9, OfficialMap.load(dir).size());
    }
}
