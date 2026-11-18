package com.duelhub.data;

import com.duelhub.CardDbTest;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GachaTest {
    @Test
    void packsAndPulls() throws Exception {
        Path info = Path.of("D:/duel/duel-hub/data/ygoprodeck/cardinfo.json");
        Assumptions.assumeTrue(Files.exists(info));
        CardDb db = CardDb.load(CardDbTest.dataDir());
        long t = System.nanoTime();
        List<Gacha.ThemeCard> themed = new ArrayList<>();
        List<Gacha.Pack> packs = Gacha.build(info, db, themed);
        System.out.printf("packs %d (themed %d) in %d ms%n", packs.size(), themed.size(), (System.nanoTime() - t) / 1_000_000);
        assertTrue(packs.size() > 400);
        Path dir = Files.createTempDirectory("gacha");
        Files.writeString(dir.resolve("packs.json"), new com.google.gson.Gson().toJson(packs));
        Files.writeString(dir.resolve("packs-theme.json"), new com.google.gson.Gson().toJson(themed));
        String seed = System.getProperty("duelhub.seedRun", "");
        if (!seed.isEmpty()) { Files.copy(dir.resolve("packs.json"), Path.of(seed, "packs.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING); Files.copy(dir.resolve("packs-theme.json"), Path.of(seed, "packs-theme.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        Gacha g = new Gacha(dir, db);
        assertEquals(Gacha.State.READY, g.state());
        Gacha.Pack skat = g.packs().get(0);
        assertEquals("SKAT", skat.id);
        assertEquals(900100001, skat.codes[0]);
        assertEquals(40, skat.size());
        int ur = 0, foil = 0, rainbow = 0;
        Gacha.Pack normal = packs.stream().filter(p -> java.util.Arrays.stream(p.tiers).distinct().count() == 4 && p.size() > 60).findFirst().orElseThrow();
        for (int i = 0; i < 300; i++) for (Gacha.Pull p : g.open(normal)) { if (p.tier() == 3) ur++; if (p.finish().equals("foil")) foil++; if (p.finish().equals("rainbow")) rainbow++; }
        System.out.printf("300 packs: UR %d, foil %d, rainbow %d, owned %d/%d%n", ur, foil, rainbow, g.owned(normal), normal.size());
        assertEquals(300, g.collection().opened);
        assertTrue(Files.exists(dir.resolve("gacha.json")));
        assertEquals(300, new Gacha(dir, db).collection().opened, "the collection is saved");
    }
}
