package com.duelhub;

import com.duelhub.data.CardDb;
import com.duelhub.data.CardScripts;
import com.duelhub.engine.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The card scripts in the mod file belong to the card database players download. */
class CardScriptsTest {
    @Test
    void everyCardLoads() throws Exception {
        CardDb db = CardDb.load(CardDbTest.dataDir());
        CardScripts scripts = new CardScripts();
        assertNotNull(scripts.read("utility.lua"));
        assertNull(scripts.read("../utility.txt"));
        List<String> without = new ArrayList<>();
        List<Integer> main = new ArrayList<>(), extra = new ArrayList<>();
        for (CardDb.Card c : db.all()) {
            if (!c.playable()) continue;
            (c.isExtra() ? extra : main).add(c.code);
            boolean vanilla = (c.type & 0x10) != 0 || c.isExtra() && (c.type & 0x20) == 0;
            if (!vanilla && scripts.read("c" + c.code + ".lua") == null && (c.alias == 0 || scripts.read("c" + c.alias + ".lua") == null)) without.add(c.code + " " + c.name);
        }
        System.out.println("playable " + (main.size() + extra.size()) + ", effect cards without a script: " + without);
        // the engine runs a card's script when the card is put into a duel
        OcgNative.Lib lib = OcgNative.load(Files.createTempDirectory("duelhub"));
        List<String> errors = new ArrayList<>();
        while (main.size() % 120 != 0 || main.size() < extra.size() * 4) main.add(main.get(0));
        for (int i = 0, x = 0; i < main.size(); i += 120, x += 30) {
            Duel.Config cfg = new Duel.Config();
            cfg.main = new int[][]{ints(main, i, i + 60), ints(main, i + 60, i + 120)};
            cfg.extra = new int[][]{ints(extra, x, x + 15), ints(extra, x + 15, x + 30)};
            cfg.bot = new boolean[]{false, false}; cfg.names = new String[]{"A", "B"};
            try (Duel d = new Duel(lib, db, scripts, cfg)) { d.start(); errors.addAll(d.errors); d.forfeit(0); }
        }
        System.out.println("script errors " + errors.size() + ": " + errors.stream().distinct().limit(10).toList());
        assertTrue(without.isEmpty(), without.toString());
        assertTrue(errors.isEmpty(), errors.stream().distinct().limit(10).toList().toString());
    }

    private static int[] ints(List<Integer> l, int from, int to) {
        return l.subList(Math.min(from, l.size()), Math.min(to, l.size())).stream().mapToInt(Integer::intValue).toArray();
    }
}
