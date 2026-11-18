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
                           Msg prompt, boolean myPrompt, boolean retry, int selectHint, String error, int myTeam,
                           boolean canUndo, int replayPos, int replayTotal) {}

    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "duelhub-engine"); t.setDaemon(true); return t; });
    private final AtomicBoolean busy = new AtomicBoolean();
    private final DataManager data;
    private Duel duel;
    private ReplayPlayer replay;
    private int side; // replays: whose side is at the bottom
    private volatile Snapshot snapshot;
    private volatile ReplayData finished; // the duel's replay once it is over

    /** Plays a saved duel back. */
    public DuelSession(DataManager data, ReplayData saved) {
        this.data = data;
        this.side = Math.max(0, Math.min(1, saved.mySeat));
        busy.set(true);
        thread.execute(() -> {
            try {
                OcgNative.Lib lib = OcgNative.load(data.dir());
                replay = new ReplayPlayer(lib, data.cards(), new ScriptDir(data.scriptsDir()), saved);
                duel = replay.duel();
                publish(null);
            } catch (Throwable e) {
                DuelHub.LOG.error("Duel Hub: could not open the replay", e);
                snapshot = new Snapshot(-1, null, 0, 0, 0, -1, List.of(), List.of(), List.of(), null, false, false, 0, String.valueOf(e.getMessage()), 0, false, -1, 0);
            } finally { busy.set(false); }
        });
    }

    public boolean isReplay() { return replay != null || snapshot != null && snapshot.replayPos() >= 0; }
    /** The finished duel as a replay file (null while it runs). */
    public ReplayData finished() { return finished; }

    /** Replays: go to step k (0 = start). */
    public void replayGoTo(int k) { run(() -> { replay.goTo(k); duel = replay.duel(); }); }
    /** Replays: watch from the other player's side. */
    public void replaySwapSide() { run(() -> side = 1 - side); }
    /** Takes back your last choice while nothing has happened yet. */
    public void undo() { run(() -> duel.undo(0)); }

    private void run(Runnable work) {
        if (!busy.compareAndSet(false, true)) return;
        thread.execute(() -> {
            try { work.run(); publish(null); }
            catch (Throwable e) { DuelHub.LOG.error("Duel Hub: engine error", e); publish(String.valueOf(e.getMessage())); }
            finally { busy.set(false); }
        });
    }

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
                snapshot = new Snapshot(-1, null, 0, 0, 0, -1, List.of(), List.of(), List.of(), null, false, false, 0, String.valueOf(e.getMessage()), 0, false, -1, 0);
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

    /**
     * The table as the screen draws it: seat 0 is at the bottom. In a replay every card is shown and
     * the chosen side is put at the bottom (the view's seats are swapped, events too).
     */
    private void publish(String error) {
        Duel d = duel;
        boolean rp = replay != null;
        int bottom = rp ? side : 0;
        Side[] sides = new Side[2];
        for (int v = 0; v < 2; v++) {
            int s = v == 0 ? bottom : 1 - bottom;
            boolean own = rp || s == 0;
            sides[v] = new Side(d.config().names[s], d.lp[s],
                    views(d, s, Ocg.HAND, own, v), array(views(d, s, Ocg.MZONE, own, v), 7), array(views(d, s, Ocg.SZONE, own, v), 8),
                    views(d, s, Ocg.GRAVE, true, v), views(d, s, Ocg.REMOVED, own, v), own ? views(d, s, Ocg.EXTRA, true, v) : List.of(),
                    d.count(s, Ocg.EXTRA), d.count(s, Ocg.DECK));
        }
        Msg p = d.prompt;
        List<Duel.Event> feed = List.copyOf(d.feed);
        List<int[]> chain = List.copyOf(d.chain);
        if (bottom == 1) { // swap seats in what the screen reads
            feed = feed.stream().map(e -> new Duel.Event(e.n(), e.kind(), 1 - e.seat(), e.code(), flip(e.from()), flip(e.to()), e.amount())).toList();
            chain = chain.stream().map(c -> new int[]{c[0], 1 - c[1]}).toList();
        }
        if (!rp && d.winner >= 0 && finished == null) finished = d.replayData();
        snapshot = new Snapshot(d.version + (rp ? replay.pos() * 100000 + side * 7 : 0), sides, d.turn, bottom == 1 ? 1 - d.turnPlayer : d.turnPlayer, d.phase,
                d.winner < 0 || d.winner == 2 || bottom == 0 ? d.winner : 1 - d.winner,
                chain, List.copyOf(d.log.subList(0, Math.min(60, d.log.size()))), feed,
                rp ? null : p, !rp && p != null && d.promptSeat == 0 && d.winner < 0, !rp && d.retry, d.selectHint, error, d.team(0),
                !rp && d.canUndo(0), rp ? replay.pos() : -1, rp ? replay.total() : 0);
    }
    private static Msg.Loc flip(Msg.Loc l) { return l == null ? null : new Msg.Loc(1 - l.controller(), l.location(), l.sequence(), l.position()); }

    private static List<CardView> views(Duel d, int seat, int loc, boolean own, int viewSeat) {
        List<Duel.CardState> raw = d.query(seat, loc);
        List<CardView> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Duel.CardState c = raw.get(i);
            if (c == null) { out.add(null); continue; }
            boolean down = c.faceDown();
            boolean hidden = (loc == Ocg.HAND && !own) || (down && !own && loc != Ocg.GRAVE);
            out.add(new CardView(hidden ? 0 : c.code, c.position, down, c.attack, c.defense, c.baseAttack, c.baseDefense,
                    c.level, c.rank, c.link, c.materials, loc, i, viewSeat));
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
