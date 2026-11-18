package com.duelhub.engine;

import com.duelhub.data.CardDb;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Plays a saved duel back (port of the website's OcgReplay). Positions are "moments": the answers after
 * which something visible happened. Going back rebuilds the duel from the start (a few ms).
 */
public final class ReplayPlayer implements AutoCloseable {
    private final OcgNative.Lib lib;
    private final CardDb db;
    private final Duel.Scripts scripts;
    private final ReplayData data;
    private final byte[][] wires;
    private final List<Integer> moments = new ArrayList<>();
    private Duel duel;
    private int applied, pos;
    public final boolean ended;

    public ReplayPlayer(OcgNative.Lib lib, CardDb db, Duel.Scripts scripts, ReplayData data) {
        if (data == null || data.v != 1 || data.seed == null || data.seed.length != 4 || data.cards == null || data.wires == null) throw new IllegalArgumentException("not a replay");
        for (int[] c : data.cards) if (c.length != 5 || !db.has(c[1])) throw new IllegalArgumentException("unknown card in replay: " + (c.length > 1 ? c[1] : -1));
        this.lib = lib; this.db = db; this.scripts = scripts; this.data = data;
        this.wires = new byte[data.wires.length][];
        for (int i = 0; i < wires.length; i++) wires[i] = Base64.getDecoder().decode(data.wires[i]);
        // one pass through the duel: note after which answers something could be seen
        Duel d = fresh();
        moments.add(0);
        int feed = d.feedSeq(), log = d.logCount();
        for (int i = 0; i < wires.length; i++) {
            d.replayAnswer(wires[i]);
            if (d.feedSeq() != feed || d.logCount() != log || i == wires.length - 1) { moments.add(i + 1); feed = d.feedSeq(); log = d.logCount(); }
        }
        ended = d.winner >= 0;
        d.close();
        duel = fresh();
    }

    private Duel fresh() {
        Duel.Config c = new Duel.Config();
        c.seed = data.seed; c.cards = data.cards; c.replay = true; c.firstPlayer = data.firstPlayer;
        c.bot = new boolean[]{false, false};
        if (data.names != null && data.names.length == 2) c.names = data.names;
        Duel d = new Duel(lib, db, scripts, c);
        d.start();
        return d;
    }

    public int total() { return moments.size() - 1; }
    public int pos() { return pos; }
    public Duel duel() { return duel; }
    public ReplayData data() { return data; }

    /** Moves to moment k (0 = the start, total = the end). */
    public void goTo(int k) {
        k = Math.max(0, Math.min(total(), k));
        int want = moments.get(k);
        if (want < applied) { duel.close(); duel = fresh(); applied = 0; }
        while (applied < want) duel.replayAnswer(wires[applied++]);
        pos = k;
    }

    @Override
    public void close() { if (duel != null) duel.close(); }
}
