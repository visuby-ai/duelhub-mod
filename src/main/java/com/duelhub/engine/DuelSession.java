package com.duelhub.engine;

import com.duelhub.DuelHub;
import com.duelhub.data.CardDb;
import com.duelhub.data.DataManager;
import com.duelhub.data.ScriptDir;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs a duel on its own thread so the game never waits for the engine (loading scripts, the bot's turn).
 * The screen only reads {@link #snapshot()}, an immutable picture of the table made after every step.
 */
public final class DuelSession implements AutoCloseable {
    /** A card as the player may see it (code 0 = hidden). */
    public record CardView(int code, int position, boolean faceDown, int atk, int def, int baseAtk, int baseDef,
                           int level, int rank, int link, int materials, int location, int sequence, int seat) {
        public boolean hidden() { return code == 0; }
        public boolean defense() { return (position & Ocg.DEFENSE) != 0; }
    }

    public record Side(String name, int lp, List<CardView> hand, CardView[] monsters, CardView[] spells,
                       List<CardView> grave, List<CardView> banished, List<CardView> extra, int extraCount, int deckCount) {}

    public record Snapshot(int version, Side[] players, int turn, int turnPlayer, int phase, int winner,
                           List<int[]> chain, List<String> log, List<Duel.Event> feed,
                           Msg prompt, boolean myPrompt, boolean retry, int selectHint, String error, int myTeam) {}

    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "duelhub-engine"); t.setDaemon(true); return t; });
    private final AtomicBoolean busy = new AtomicBoolean();
    private final DataManager data;
    private Duel duel;
    private volatile Snapshot snapshot;

    public DuelSession(DataManager data, Duel.Config cfg) {
        this.data = data;
        busy.set(true);
        thread.execute(() -> {
            try {
                OcgNative.Lib lib = OcgNative.load(data.dir());
                duel = new Duel(lib, data.cards(), new ScriptDir(data.scriptsDir()), cfg);
                duel.start();
                publish(null);
            } catch (Throwable e) {
                DuelHub.LOG.error("Duel Hub: could not start the duel", e);
                snapshot = new Snapshot(-1, null, 0, 0, 0, -1, List.of(), List.of(), List.of(), null, false, false, 0, String.valueOf(e.getMessage()), 0);
            } finally { busy.set(false); }
        });
    }

    public Snapshot snapshot() { return snapshot; }
    /** True while the engine is working (the screen ignores clicks meanwhile). */
    public boolean busy() { return busy.get(); }

    /** Sends your answer to the current question. */
    public void answer(Resp r) {
        if (!busy.compareAndSet(false, true)) return;
        thread.execute(() -> {
            try { duel.respond(0, r); publish(null); }
            catch (Throwable e) { DuelHub.LOG.error("Duel Hub: engine error", e); publish(String.valueOf(e.getMessage())); }
            finally { busy.set(false); }
        });
    }

    /** Lets the AI answer the current question for you. */
    public void auto() {
        if (!busy.compareAndSet(false, true)) return;
        thread.execute(() -> {
            try { Resp r = duel.helperAnswer(); if (r != null) duel.respond(0, r); publish(null); }
            catch (Throwable e) { DuelHub.LOG.error("Duel Hub: engine error", e); publish(String.valueOf(e.getMessage())); }
            finally { busy.set(false); }
        });
    }

    /** Zone answers: (seat, location, sequence) → the core's player numbering. */
    public void answerPlaces(int type, int[][] seatZones) {
        if (!busy.compareAndSet(false, true)) return;
        thread.execute(() -> {
            try { duel.respond(0, Resp.places(type, duel.zonesForCore(seatZones))); publish(null); }
            finally { busy.set(false); }
        });
    }

    private void publish(String error) {
        Duel d = duel;
        CardDb db = d.db();
        Side[] sides = new Side[2];
        for (int s = 0; s < 2; s++) {
            boolean own = s == 0;
            sides[s] = new Side(d.config().names[s], d.lp[s],
                    views(d, s, Ocg.HAND, own), array(views(d, s, Ocg.MZONE, own), 7), array(views(d, s, Ocg.SZONE, own), 8),
                    views(d, s, Ocg.GRAVE, true), views(d, s, Ocg.REMOVED, own), own ? views(d, s, Ocg.EXTRA, true) : List.of(),
                    d.count(s, Ocg.EXTRA), d.count(s, Ocg.DECK));
        }
        Msg p = d.prompt;
        snapshot = new Snapshot(d.version, sides, d.turn, d.turnPlayer, d.phase, d.winner,
                List.copyOf(d.chain), List.copyOf(d.log.subList(0, Math.min(60, d.log.size()))), List.copyOf(d.feed),
                p, p != null && d.promptSeat == 0 && d.winner < 0, d.retry, d.selectHint, error, d.team(0));
    }

    private static List<CardView> views(Duel d, int seat, int loc, boolean own) {
        List<Duel.CardState> raw = d.query(seat, loc);
        List<CardView> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Duel.CardState c = raw.get(i);
            if (c == null) { out.add(null); continue; }
            boolean down = c.faceDown();
            boolean hidden = (loc == Ocg.HAND && !own) || (down && !own && loc != Ocg.GRAVE);
            out.add(new CardView(hidden ? 0 : c.code, c.position, down, c.attack, c.defense, c.baseAttack, c.baseDefense,
                    c.level, c.rank, c.link, c.materials, loc, i, seat));
        }
        if (loc != Ocg.MZONE && loc != Ocg.SZONE) out.removeIf(x -> x == null);
        return out;
    }

    private static CardView[] array(List<CardView> l, int n) {
        CardView[] a = new CardView[n];
        for (int i = 0; i < Math.min(n, l.size()); i++) a[i] = l.get(i);
        return a;
    }

    @Override
    public void close() {
        thread.execute(() -> { if (duel != null) duel.close(); duel = null; });
        thread.shutdown();
    }
}
