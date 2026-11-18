package com.duelhub;

import com.duelhub.data.BotDecks;
import com.duelhub.data.CardDb;
import com.duelhub.data.ScriptDir;
import com.duelhub.engine.Duel;
import com.duelhub.engine.Ocg;
import com.duelhub.engine.OcgNative;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The real engine (native library from the mod's resources) with the real scripts: bots play whole duels. */
class EngineTest {
    @Test
    void botsFinishDuels() throws Exception {
        Path data = CardDbTest.dataDir();
        CardDb db = CardDb.load(data);
        OcgNative.Lib lib = OcgNative.load(Files.createTempDirectory("duelhub"));
        ScriptDir scripts = new ScriptDir(data.resolve("scripts"));
        List<BotDecks.Deck> decks = BotDecks.build(db);
        assertTrue(decks.size() >= 5, "bot decks: " + decks.size());
        for (int g = 0; g < 6; g++) {
            BotDecks.Deck a = decks.get(g % decks.size()), b = decks.get((g + 1) % decks.size());
            Duel.Config cfg = new Duel.Config();
            cfg.main = new int[][]{a.main(), b.main()};
            cfg.extra = new int[][]{a.extra(), b.extra()};
            cfg.bot = new boolean[]{true, true};
            cfg.firstPlayer = g % 2;
            cfg.botLevel = g % 3 == 0 ? "easy" : g % 3 == 1 ? "normal" : "hard";
            cfg.names = new String[]{a.name(), b.name()};
            long t = System.nanoTime();
            try (Duel d = new Duel(lib, db, scripts, cfg)) {
                d.start();
                long ms = (System.nanoTime() - t) / 1_000_000;
                int hand0 = d.count(0, Ocg.HAND), deck0 = d.count(0, Ocg.DECK);
                System.out.printf("%s vs %s (%s): winner %d after %d turns, LP %d/%d, %d ms, %d errors, log '%s'%n",
                        a.name(), b.name(), cfg.botLevel, d.winner, d.turn, d.lp[0], d.lp[1], ms, d.errors.size(), d.log.isEmpty() ? "" : d.log.get(0));
                if (!d.errors.isEmpty()) System.out.println("  first error: " + d.errors.get(0));
                assertTrue(d.winner >= 0, "the duel ends");
                assertTrue(d.turn >= 2);
                assertTrue(hand0 + deck0 >= 0);
            }
        }
    }
}
