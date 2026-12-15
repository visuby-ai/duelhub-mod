package com.duelhub.engine;

import com.duelhub.DuelHub;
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
public final class DuelSession implements Session {
    /** A card as the player may see it (code 0 = hidden). */
    public record CardView(int code, int position, boolean faceDown, int atk, int def, int baseAtk, int baseDef,
                           int level, int rank, int link, int materials, int location, int sequence, int seat) {
        public boolean hidden() { return code == 0; }
        public boolean defense() { return (position & Ocg.DEFENSE) != 0; }
    }

    public record Side(String name, int lp, List<CardView> hand, CardView[] monsters, CardView[] spells,
                       List<CardView> grave, List<CardView> banished, List<CardView> extra, int extraCount, int deckCount) {}

    /** The table from one player's side: seat 0 of the view is always the player at the bottom. */
    public record Snapshot(int version, Side[] players, int turn, int turnPlayer, int phase, int winner,
                           List<int[]> chain, List<String> log, List<Duel.Event> feed,
                           Msg prompt, boolean myPrompt, boolean retry, int selectHint, String error, int myTeam,
                           boolean canUndo, int replayPos, int replayTotal) {
        public static Snapshot failed(String error) { return new Snapshot(-1, null, 0, 0, 0, -1, List.of(), List.of(), List.of(), null, false, false, 0, error, 0, false, -1, 0); }
    }

    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "duelhub-engine"); t.setDaemon(true); return t; });
    private final AtomicBoolean busy = new AtomicBoolean();
    private Duel duel;
    private ReplayPlayer replay;
    private int side; // replays: whose side is at the bottom
    private volatile Snapshot snapshot;
    private volatile ReplayData finished; // the duel's replay once it is over
    private final boolean hotseat; // two people on this computer: the table turns to whoever has to answer
    private volatile int answeredAt;

    /** A duel on this computer (you are seat 0). */
    public DuelSession(DataManager data, Duel.Config cfg) {
        hotseat = !cfg.bot[0] && !cfg.bot[1];
        busy.set(true);
        thread.execute(() -> {
            try {
                OcgNative.Lib lib = OcgNative.load(data.dir());
                duel = new Duel(lib, data.cards(), new ScriptDir(data.scriptsDir()), cfg);
                duel.start();
                publish(null);
            } catch (Throwable e) {
                DuelHub.LOG.error("Duel Hub: could not start the duel", e);
                snapshot = Snapshot.failed(String.valueOf(e.getMessage()));
            } finally { busy.set(false); }
        });
    }

    /** Plays a saved duel back. */
    public DuelSession(DataManager data, ReplayData saved) {
        this.side = Math.max(0, Math.min(1, saved.mySeat));
        hotseat = false;
        busy.set(true);
        thread.execute(() -> {
            try {
                OcgNative.Lib lib = OcgNative.load(data.dir());
                replay = new ReplayPlayer(lib, data.cards(), new ScriptDir(data.scriptsDir()), saved);
                duel = replay.duel();
                publish(null);
            } catch (Throwable e) {
                DuelHub.LOG.error("Duel Hub: could not open the replay", e);
                snapshot = Snapshot.failed(String.valueOf(e.getMessage()));
            } finally { busy.set(false); }
        });
    }

    @Override public Snapshot snapshot() { return snapshot; }
    @Override public boolean busy() { return busy.get(); }
    @Override public ReplayData finished() { return finished; }

    /** Whose table it is: you, or in a two-player duel here whoever has to answer. */
    private int me() { return hotseat && duel.promptSeat >= 0 ? duel.promptSeat : 0; }
    private void noteAnswer() { Snapshot s = snapshot; answeredAt = s == null || s.feed().isEmpty() ? 0 : s.feed().get(s.feed().size() - 1).n(); }
    @Override public int answeredAt() { return answeredAt; }
    @Override public void answer(Resp r) { run(() -> { noteAnswer(); duel.respond(me(), r); }); }
    @Override public void answerPlaces(int type, int[][] seatZones) {
        run(() -> { // the zones name players as the table shows them (0 = the one answering)
            noteAnswer();
            int me = me();
            int[][] z = new int[seatZones.length][];
            for (int i = 0; i < z.length; i++) z[i] = new int[]{seatZones[i][0] == 0 ? me : 1 - me, seatZones[i][1], seatZones[i][2]};
            duel.respond(me, Resp.places(type, duel.zonesForCore(z)));
        });
    }
    @Override public void auto() { run(() -> { Resp r = duel.helperAnswer(); noteAnswer(); if (r != null) duel.respond(me(), r); }); }
    @Override public void undo() { run(() -> duel.undo(me())); }
    @Override public void replayGoTo(int k) { run(() -> { replay.goTo(k); duel = replay.duel(); }); }
    @Override public void replaySwapSide() { run(() -> side = 1 - side); }

    private void run(Runnable work) {
        if (!busy.compareAndSet(false, true)) return;
        thread.execute(() -> {
            try { work.run(); publish(null); }
            catch (Throwable e) { DuelHub.LOG.error("Duel Hub: engine error", e); publish(String.valueOf(e.getMessage())); }
            finally { busy.set(false); }
        });
    }

    private void publish(String error) {
        Duel d = duel;
        if (replay == null && d.winner >= 0 && finished == null) finished = d.replayData();
        snapshot = replay != null ? build(d, side, true, replay.pos(), replay.total(), error) : build(d, me(), false, -1, 0, error);
    }

    /**
     * The table as seen from {@code bottom}'s side: that player's cards are shown, the other's hidden
     * (unless {@code reveal}, for replays); seats in the result are swapped so that the bottom player is 0.
     * Only the bottom player sees their question.
     */
    public static Snapshot build(Duel d, int bottom, boolean reveal, int replayPos, int replayTotal, String error) { return build(d, bottom, reveal, false, replayPos, replayTotal, error); }

    /** watcher: someone watching a duel between players — both hands hidden, no questions. */
    public static Snapshot build(Duel d, int bottom, boolean reveal, boolean watcher, int replayPos, int replayTotal, String error) {
        Side[] sides = new Side[2];
        for (int v = 0; v < 2; v++) {
            int s = v == 0 ? bottom : 1 - bottom;
            boolean own = reveal || (!watcher && s == bottom);
            sides[v] = new Side(d.config().names[s], d.lp[s],
                    views(d, s, Ocg.HAND, own, v), array(views(d, s, Ocg.MZONE, own, v), 7), array(views(d, s, Ocg.SZONE, own, v), 8),
                    views(d, s, Ocg.GRAVE, true, v), views(d, s, Ocg.REMOVED, own, v), own ? views(d, s, Ocg.EXTRA, true, v) : List.of(),
                    d.count(s, Ocg.EXTRA), d.count(s, Ocg.DECK));
        }
        List<Duel.Event> feed = d.feed.stream().map(e -> e.kind().equals("move") && e.code() != 0 && !reveal && !seen(e, watcher ? -1 : bottom)
                ? new Duel.Event(e.n(), e.kind(), e.seat(), 0, e.from(), e.to(), e.amount()) : e).toList();
        List<int[]> chain = List.copyOf(d.chain);
        if (bottom == 1) { // swap seats in what the screen reads
            feed = feed.stream().map(e -> new Duel.Event(e.n(), e.kind(), 1 - e.seat(), e.code(), flip(e.from()), flip(e.to()), e.amount())).toList();
            chain = chain.stream().map(c -> new int[]{c[0], 1 - c[1]}).toList();
        }
        boolean rp = replayPos >= 0;
        Msg p = d.prompt;
        boolean mine = !rp && !watcher && p != null && d.promptSeat == bottom && d.winner < 0;
        return new Snapshot(d.version + (rp ? replayPos * 100000 + bottom * 7 : 0), sides, d.turn, bottom == 1 ? 1 - d.turnPlayer : d.turnPlayer, d.phase,
                d.winner < 0 || d.winner == 2 || bottom == 0 ? d.winner : 1 - d.winner,
                chain, List.copyOf(d.log.subList(0, Math.min(60, d.log.size()))), feed,
                mine ? p : null, mine, mine && d.retry, mine ? d.selectHint : 0, error, d.team(bottom),
                !rp && !watcher && d.canUndo(bottom), replayPos, replayTotal);
    }
    /** May this player know which card moved? Their own, or one that was or becomes public. */
    private static boolean seen(Duel.Event e, int viewer) {
        return open(e.from()) || open(e.to()) || (e.from() != null && e.from().controller() == viewer && e.from().location() != 0) || (e.to() != null && e.to().controller() == viewer);
    }
    private static boolean open(Msg.Loc l) {
        return l != null && (l.location() == Ocg.GRAVE || ((l.location() & (Ocg.MZONE | Ocg.SZONE | Ocg.REMOVED)) != 0 && (l.position() & Ocg.FACEDOWN) == 0));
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
