package com.duelhub;

import com.duelhub.data.BotDecks;
import com.duelhub.data.CardDb;
import com.duelhub.data.ScriptDir;
import com.duelhub.engine.*;
import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** What the server sends each player in a duel between players: their side only, through JSON. */
class RemoteViewTest {
    @Test
    void viewsThroughJson() throws Exception {
        CardDb db = CardDb.load(CardDbTest.dataDir());
        OcgNative.Lib lib = OcgNative.load(Files.createTempDirectory("duelhub"));
        ScriptDir scripts = new ScriptDir(CardDbTest.dataDir().resolve("scripts"));
        List<BotDecks.Deck> decks = BotDecks.build(db);
        Duel.Config cfg = new Duel.Config();
        cfg.main = new int[][]{decks.get(0).main(), decks.get(1).main()}; cfg.extra = new int[][]{decks.get(0).extra(), decks.get(1).extra()};
        cfg.bot = new boolean[]{false, false}; cfg.firstPlayer = 1; cfg.names = new String[]{"A", "B"};
        Gson gson = new Gson();
        try (Duel d = new Duel(lib, db, scripts, cfg)) {
            d.start();
            int answered = 0, secrets = 0;
            for (int step = 0; step < 300 && d.winner < 0; step++) {
                for (int s = 0; s < 2; s++) {
                    DuelSession.Snapshot snap = gson.fromJson(gson.toJson(DuelSession.build(d, s, false, -1, 0, null)), DuelSession.Snapshot.class);
                    assertEquals(cfg.names[s], snap.players()[0].name(), "the player is at the bottom");
                    assertTrue(snap.players()[1].hand().stream().allMatch(DuelSession.CardView::hidden), "the other hand is hidden");
                    assertTrue(snap.players()[0].hand().stream().noneMatch(DuelSession.CardView::hidden), "your hand is shown");
                    assertEquals(d.promptSeat == s && d.winner < 0, snap.myPrompt());
                    if (!snap.myPrompt()) assertNull(snap.prompt(), "no peeking at the other's options");
                    for (Duel.Event e : snap.feed()) if (e.kind().equals("move") && e.to() != null && e.from() != null && e.from().location() == Ocg.DECK) {
                        boolean secret = e.to().controller() == 1 && (e.to().location() == Ocg.HAND || e.to().location() == Ocg.SZONE && (e.to().position() & Ocg.FACEDOWN) != 0);
                        if (secret) { assertEquals(0, e.code(), "cards the other player adds or Sets stay secret in the animations"); secrets++; }
                        else if (e.to().controller() == 0) { assertNotEquals(0, e.code(), "your own cards are named"); }
                    }
                }
                // the player asked answers like the AI would, through raw bytes (as a client sends them)
                Resp r = d.helperAnswer();
                assertTrue(d.respond(d.promptSeat, Resp.raw(r.bytes)) || d.retry);
                answered++;
            }
            System.out.println("answers through raw bytes: " + answered + ", winner " + d.winner + ", turn " + d.turn + ", hidden moves " + secrets);
            d.forfeit(0);
        }
    }
}
