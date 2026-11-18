package com.duelhub;

import com.duelhub.data.CardDb;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Reads the real card database (the website's copy, path given by -Dduelhub.devData). */
public class CardDbTest {
    public static Path dataDir() {
        String p = System.getProperty("duelhub.devData", "");
        Assumptions.assumeTrue(!p.isEmpty() && Files.exists(Path.of(p, "cards.cdb")), "no dev card data");
        return Path.of(p);
    }

    @Test
    void readsCardsCdb() throws Exception {
        long t = System.nanoTime();
        CardDb db = CardDb.load(dataDir());
        System.out.printf("cards %d in %d ms%n", db.size(), (System.nanoTime() - t) / 1_000_000);
        CardDb.Card dm = db.get(46986414);
        assertNotNull(dm);
        assertEquals("Dark Magician", dm.name);
        assertEquals(2500, dm.atk);
        assertEquals(2100, dm.def);
        assertEquals(7, dm.level());
        assertTrue(dm.desc.length() > 20);
        assertEquals(46986414, db.byName("Dark Magician"));
        System.out.println("sample: " + db.name(89631139) + " / " + db.get(89631139).desc.substring(0, 40));
    }
}
