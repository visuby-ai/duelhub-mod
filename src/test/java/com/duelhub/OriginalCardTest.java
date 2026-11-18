package com.duelhub;

import com.duelhub.data.BotDecks;
import com.duelhub.data.CardDb;
import com.duelhub.data.ScriptDir;
import com.duelhub.engine.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Shirogane Katsumi (Duel Hub original) loads from the mod and its effect works. */
class OriginalCardTest {
    @Test
    void katsumi() throws Exception {
        CardDb db = CardDb.load(CardDbTest.dataDir());
        CardDb.Card k = db.get(900100001);
        assertNotNull(k); assertTrue(k.original); assertTrue(k.playable()); assertEquals("SKAT", k.packId);
        OcgNative.Lib lib = OcgNative.load(Files.createTempDirectory("duelhub"));
        ScriptDir scripts = new ScriptDir(CardDbTest.dataDir().resolve("scripts"));
        List<BotDecks.Deck> decks = BotDecks.build(db);
        List<int[]> cards = new ArrayList<>();
        for (int c : decks.get(0).main()) cards.add(new int[]{0, c, Ocg.DECK, 0, Ocg.FACEDOWN_DEFENSE});
        for (int c : decks.get(1).main()) cards.add(new int[]{1, c, Ocg.DECK, 0, Ocg.FACEDOWN_DEFENSE});
        cards.add(new int[]{0, 900100001, Ocg.MZONE, 2, Ocg.FACEUP_ATTACK});
        cards.add(new int[]{1, 14558127, Ocg.MZONE, 1, Ocg.FACEUP_ATTACK}); // Ash Blossom on their field
        Duel.Config cfg = new Duel.Config();
        cfg.cards = cards.toArray(int[][]::new); cfg.bot = new boolean[]{false, false};
        try (Duel d = new Duel(lib, db, scripts, cfg)) {
            d.start();
            assertTrue(d.errors.isEmpty(), "script loads: " + d.errors);
            for (int i = 0; i < 8 && d.prompt != null && d.prompt.type == Ocg.MSG_SELECT_CHAIN; i++) d.respond(d.promptSeat, Resp.chain(-1));
            Msg p = d.prompt;
            assertEquals(Ocg.MSG_SELECT_IDLECMD, p.type);
            int act = -1;
            for (int i = 0; i < p.activates.size(); i++) if (p.activates.get(i).code == 900100001) act = i;
            assertTrue(act >= 0, "its effect can be activated");
            d.respond(0, Resp.idle(Ocg.IDLE_ACTIVATE, act));
            assertEquals(Ocg.MSG_SELECT_CARD, d.prompt.type);
            d.respond(0, Resp.cards(Ocg.R_SELECT_CARD, new int[]{0}));
            for (int i = 0; i < 8 && d.prompt != null && d.prompt.type == Ocg.MSG_SELECT_CHAIN; i++) d.respond(d.promptSeat, Resp.chain(-1));
            assertTrue(d.query(1, Ocg.GRAVE).stream().anyMatch(c -> c != null && c.code == 14558127), "negated and destroyed");
        }
    }
}
