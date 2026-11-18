package com.duelhub;

import com.duelhub.data.CardDb;
import com.duelhub.data.ThaiText;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ThaiTest {
    @Test
    void thaiTexts() throws Exception {
        Path web = Path.of("D:/duel/duel-hub/data");
        Assumptions.assumeTrue(Files.exists(web.resolve(ThaiText.FILE)));
        CardDb db = CardDb.load(CardDbTest.dataDir());
        int n = db.attachThai(ThaiText.loadCards(web));
        System.out.println("cards with Thai text: " + n + " of " + db.size());
        assertTrue(n > 10000);
        CardDb.Card dh = db.get(53129443); // Dark Hole
        assertNotNull(dh.descTh);
        System.out.println("Dark Hole: " + dh.text(true));
        assertEquals(dh.desc, dh.text(false));
        assertTrue(ThaiText.loadSystem().size() > 50, "Thai question texts in the mod");
    }
}
