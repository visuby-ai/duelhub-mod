package com.duelhub;

import com.duelhub.data.BotDecks;
import com.duelhub.data.CardDb;
import com.duelhub.data.ScriptDir;
import com.duelhub.engine.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Replays end like the real duel (stepping and jumping alike); undo takes back an answer that changed nothing. */
class ReplayUndoTest {
    static String table(Duel d) {
        StringBuilder b = new StringBuilder("T" + d.turn + " W" + d.winner + " LP" + d.lp[0] + "/" + d.lp[1] + " L" + d.logCount());
        for (int s = 0; s < 2; s++) for (int loc : new int[]{Ocg.HAND, Ocg.MZONE, Ocg.SZONE, Ocg.GRAVE, Ocg.REMOVED})
            for (Duel.CardState c : d.query(s, loc)) b.append(c == null ? "." : c.code + ":" + c.position + ":" + c.attack).append(',');
        return b.toString();
    }

    @Test
    void replaysAndUndo() throws Exception {
        CardDb db = CardDb.load(CardDbTest.dataDir());
        OcgNative.Lib lib = OcgNative.load(Files.createTempDirectory("duelhub"));
        ScriptDir scripts = new ScriptDir(CardDbTest.dataDir().resolve("scripts"));
        List<BotDecks.Deck> decks = BotDecks.build(db);
        for (int g = 0; g < 3; g++) {
            Duel.Config cfg = new Duel.Config();
            BotDecks.Deck a = decks.get(g), b = decks.get(g + 1);
            cfg.main = new int[][]{a.main(), b.main()}; cfg.extra = new int[][]{a.extra(), b.extra()};
            cfg.bot = new boolean[]{true, true}; cfg.firstPlayer = g % 2;
            try (Duel d = new Duel(lib, db, scripts, cfg)) {
                d.start();
                ReplayData data = d.replayData();
                String real = table(d);
                try (ReplayPlayer r = new ReplayPlayer(lib, db, scripts, data)) {
                    assertTrue(r.ended);
                    r.goTo(r.total());
                    assertEquals(real, table(r.duel()), "replay ends like the duel");
                    try (ReplayPlayer step = new ReplayPlayer(lib, db, scripts, data)) {
                        for (int k = 1; k <= r.total(); k++) {
                            step.goTo(k); r.goTo(0); r.goTo(k);
                            assertEquals(table(r.duel()), table(step.duel()), "step " + k);
                        }
                    }
                    System.out.printf("replay %d: %d answers, %d steps, turn %d%n", g, data.wires.length, r.total(), data.turns);
                }
            }
        }
        // undo: a person (seat 0) activates or summons, then takes it back at the zone question
        Duel.Config cfg = new Duel.Config();
        BotDecks.Deck a = decks.get(0), b = decks.get(1);
        cfg.main = new int[][]{a.main(), b.main()}; cfg.extra = new int[][]{a.extra(), b.extra()};
        cfg.bot = new boolean[]{false, true}; cfg.firstPlayer = 0;
        int undone = 0;
        try (Duel d = new Duel(lib, db, scripts, cfg)) {
            d.start();
            for (int guard = 0; guard < 400 && d.winner < 0 && undone < 3; guard++) {
                Msg p = d.prompt;
                assertNotNull(p);
                if (p.type == Ocg.MSG_SELECT_IDLECMD && !p.summons.isEmpty()) {
                    String before = table(d);
                    d.respond(0, Resp.idle(Ocg.IDLE_SUMMON, 0));
                    if (d.prompt != null && (d.prompt.type == Ocg.MSG_SELECT_PLACE || d.prompt.type == Ocg.MSG_SELECT_POSITION || d.prompt.type == Ocg.MSG_SELECT_TRIBUTE) && d.canUndo(0)) {
                        assertTrue(d.undo(0));
                        assertEquals(Ocg.MSG_SELECT_IDLECMD, d.prompt.type);
                        assertEquals(before, table(d), "same table after undo");
                        undone++;
                    }
                    d.respond(0, d.helperAnswer());
                } else d.respond(0, d.helperAnswer());
            }
        }
        System.out.println("undone summons: " + undone);
        assertTrue(undone > 0, "an undo happened");
    }
}
