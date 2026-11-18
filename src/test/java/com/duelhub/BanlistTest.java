package com.duelhub;

import com.duelhub.data.Banlists;
import com.duelhub.data.CardDb;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BanlistTest {
    @Test
    void tcgAndOcg() throws Exception {
        CardDb db = CardDb.load(CardDbTest.dataDir());
        Path dir = Files.createTempDirectory("ban");
        Banlists.download(dir);
        Banlists b = Banlists.load(dir);
        Banlists.List_ tcg = b.get("TCG"), ocg = b.get("OCG");
        assertNotNull(tcg); assertNotNull(ocg);
        System.out.println(tcg.title() + ": " + tcg.limits().size() + " entries, " + ocg.title() + ": " + ocg.limits().size());
        int forbidden = tcg.limits().entrySet().stream().filter(e -> e.getValue() == 0 && db.has(e.getKey())).findFirst().orElseThrow().getKey();
        assertEquals(0, tcg.limit(forbidden));
        List<String> over = Banlists.over(tcg, List.of(forbidden, 46986414, 46986414, 46986414), db);
        assertEquals(1, over.size(), over.toString());
        assertTrue(Banlists.over(tcg, List.of(46986414, 46986414, 46986414), db).isEmpty(), "3 Dark Magician is fine");
        assertTrue(Banlists.over(null, List.of(forbidden), db).isEmpty(), "no banlist: anything goes");
    }
}
