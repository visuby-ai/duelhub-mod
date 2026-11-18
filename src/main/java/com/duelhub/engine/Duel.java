package com.duelhub.engine;

import com.duelhub.data.CardDb;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One duel on the card engine (port of the website's OcgDuel). Not thread-safe: a {@link DuelSession}
 * runs it on its own thread. Seats are the players as the mod sees them (0 = you); the core counts
 * players by turn order (team 0 = whoever goes first), which is mapped here.
 */
public final class Duel implements AutoCloseable {
    public interface Scripts { byte[] read(String name); }

    public static final class Config {
        public int[][] main = new int[2][], extra = new int[2][];
        public boolean[] bot = {false, true};
        public int firstPlayer = 0;
        public String botLevel = "normal";
        public String[] names = {"You", "AI"};
        public long[] seed;
        /** A replay: the cards in their original order ([team, code, location, sequence, position]); nothing is shuffled. */
        public int[][] cards;
        /** Replay mode: nobody answers by themselves; answers come only through {@link #replayAnswer}. */
        public boolean replay;
    }

    /** Something that happened, for the log and animations. */
    public record Event(int n, String kind, int seat, int code, Msg.Loc from, Msg.Loc to, int amount) {}

    private final OcgNative.Lib lib;
    private final CardDb db;
    private final Scripts scripts;
    private final Config cfg;
    private Pointer handle;
    private final int[] seatOfTeam, teamOfSeat;
    private final Bot bot;
    private final Map<Integer, Memory> setcodeMem = new ConcurrentHashMap<>();
    // keep the callbacks reachable for as long as the duel lives (JNA would otherwise free them)
    private final OcgNative.DataReader cardReader;
    private final OcgNative.DataReaderDone cardReaderDone;
    private final OcgNative.ScriptReader scriptReader;
    private final OcgNative.LogHandler logHandler;

    // state the engine reports through messages
    public Msg prompt; public int promptSeat = -1;
    public boolean retry;
    public int winner = -1; // seat, 2 = draw
    public int turn, turnPlayer, phase;
    public final int[] lp = {8000, 8000}; // by seat
    public final List<String> log = new ArrayList<>();
    public final List<int[]> chain = new ArrayList<>(); // [code, seat]
    public final List<Event> feed = new ArrayList<>();
    public final List<String> errors = Collections.synchronizedList(new ArrayList<>());
    public int selectHint; // HINT_SELECTMSG for the current question
    private int feedSeq, logCount;
    public int version;

    // Undo / replay: same seed + same cards + same answers = the same duel.
    private long[] seed;
    private final List<int[]> setup = new ArrayList<>(); // [team, code, location, sequence, position], in order
    private final List<byte[]> wires = new ArrayList<>(); // every answer sent to the core
    private java.util.ArrayDeque<byte[]> queue;           // answers to replay while rebuilding (or a replay's next ones)
    private boolean changed;                               // the core reported more than hints and questions
    private final List<int[]> undoStack = new ArrayList<>(); // [seat, answers before]

    public Duel(OcgNative.Lib lib, CardDb db, Scripts scripts, Config cfg) {
        this.lib = lib; this.db = db; this.scripts = scripts; this.cfg = cfg;
        this.seatOfTeam = cfg.firstPlayer == 0 ? new int[]{0, 1} : new int[]{1, 0};
        this.teamOfSeat = new int[]{seatOfTeam[0] == 0 ? 0 : 1, seatOfTeam[0] == 1 ? 0 : 1};
        this.bot = new Bot(db, cfg.botLevel);
        this.turnPlayer = cfg.firstPlayer;

        cardReader = (payload, code, data) -> {
            CardDb.Card c = db.get(code);
            OcgNative.CardData d = new OcgNative.CardData(data);
            if (c != null) {
                d.code = c.code; d.alias = c.alias; d.type = c.type; d.level = c.level(); d.attribute = c.attribute; d.race = c.race;
                d.attack = c.atk; d.defense = c.def; d.lscale = c.lscale(); d.rscale = c.rscale(); d.link_marker = c.linkMarker();
                d.setcodes = setcodeMem.computeIfAbsent(code, k -> {
                    Memory m = new Memory(10); // up to four archetype codes, zero-terminated
                    long sc = c.setcode; int n = 0;
                    for (int i = 0; i < 4; i++) { int v = (int) (sc & 0xffff); sc >>>= 16; if (v != 0) m.setShort(2L * n++, (short) v); }
                    m.setShort(2L * n, (short) 0);
                    return m;
                });
            } else { d.code = code; d.setcodes = setcodeMem.computeIfAbsent(0, k -> { Memory m = new Memory(2); m.setShort(0, (short) 0); return m; }); }
            d.write();
        };
        cardReaderDone = (payload, data) -> {};
        scriptReader = (payload, duel, name) -> {
            byte[] src = scripts.read(name);
            if (src == null) return 0;
            return lib.OCG_LoadScript(duel, src, src.length, name);
        };
        logHandler = (payload, text, type) -> { if (errors.size() < 50) errors.add(text); };
    }

    public int seat(int team) { return seatOfTeam[team & 1]; }
    public int team(int seat) { return teamOfSeat[seat & 1]; }
    public CardDb db() { return db; }

    /** Builds the duel, puts the (shuffled) decks in and runs until someone has to answer. */
    public void start() {
        SecureRandom rng = new SecureRandom();
        seed = cfg.seed != null ? cfg.seed : new long[]{rng.nextLong(), rng.nextLong(), rng.nextLong(), rng.nextLong()};
        setup.clear();
        if (cfg.cards != null) for (int[] c : cfg.cards) setup.add(c.clone());
        else for (int seat = 0; seat < 2; seat++) {
            int team = team(seat);
            List<Integer> deck = new ArrayList<>();
            for (int c : cfg.main[seat]) deck.add(c);
            Collections.shuffle(deck, rng); // the core does not shuffle the Main Deck itself
            for (int c : deck) setup.add(new int[]{team, c, Ocg.DECK, 0, Ocg.FACEDOWN_DEFENSE});
            for (int c : cfg.extra[seat]) setup.add(new int[]{team, c, Ocg.EXTRA, 0, Ocg.FACEDOWN_DEFENSE});
        }
        if (cfg.replay) queue = new java.util.ArrayDeque<>();
        boot();
        run();
    }

    private void boot() {
        OcgNative.DuelOptions o = new OcgNative.DuelOptions();
        System.arraycopy(seed, 0, o.seed, 0, 4);
        o.flags = Ocg.MODE_MR5;
        o.cardReader = cardReader; o.cardReaderDone = cardReaderDone; o.scriptReader = scriptReader; o.logHandler = logHandler;
        PointerByReference out = new PointerByReference();
        int status = lib.OCG_CreateDuel(out, o);
        if (status != 0) throw new IllegalStateException("the card engine could not create the duel (" + status + ")");
        handle = out.getValue();
        for (String s : new String[]{"constant.lua", "utility.lua"}) {
            byte[] src = scripts.read(s);
            if (src == null) throw new IllegalStateException("card scripts missing: " + s);
            lib.OCG_LoadScript(handle, src, src.length, s);
        }
        for (int[] c : setup) {
            OcgNative.NewCardInfo i = new OcgNative.NewCardInfo();
            i.team = (byte) c[0]; i.duelist = 0; i.code = c[1]; i.con = (byte) c[0]; i.loc = c[2]; i.seq = c[3]; i.pos = c[4];
            lib.OCG_DuelNewCard(handle, i);
        }
        lib.OCG_StartDuel(handle);
    }

    private void resetState() {
        prompt = null; promptSeat = -1; retry = false; winner = -1; turn = 0; turnPlayer = cfg.firstPlayer; phase = 0;
        lp[0] = lp[1] = 8000; log.clear(); chain.clear(); feed.clear(); feedSeq = 0; logCount = 0; selectHint = 0;
    }

    /** Rebuilds the duel from the start with the first n answers (the table, log and feed come out the same). */
    private void rebuild(int n) {
        int errs = errors.size();
        if (handle != null) { lib.OCG_DestroyDuel(handle); handle = null; }
        List<byte[]> keep = new ArrayList<>(wires.subList(0, n));
        wires.clear();
        resetState();
        queue = new java.util.ArrayDeque<>(keep);
        boot();
        run();
        queue = cfg.replay ? new java.util.ArrayDeque<>() : null;
        while (errors.size() > errs) errors.remove(errors.size() - 1); // replaying logs the same script errors again
    }

    /** Processes until a human must answer (bots answer here) or the duel ends. */
    public void run() {
        for (int guard = 0; guard < 20000 && winner < 0; guard++) {
            int status = lib.OCG_DuelProcess(handle);
            IntByReference len = new IntByReference();
            Pointer p = lib.OCG_DuelGetMessage(handle, len);
            if (p != null && len.getValue() > 0) {
                for (Msg m : Msg.parseAll(p.getByteArray(0, len.getValue()))) {
                    if (m.type == Ocg.MSG_RETRY) { retry = true; continue; }
                    if (Ocg.isPrompt(m.type)) { prompt = m; promptSeat = seat(m.player); retry = false; }
                    else if (m.type != Ocg.MSG_HINT) changed = true;
                    track(m);
                }
            }
            if (status == Ocg.STATUS_END || winner >= 0) { prompt = null; break; }
            if (status == Ocg.STATUS_AWAITING) {
                if (prompt == null) break;
                if (queue != null) { if (queue.isEmpty()) break; sendRaw(queue.poll()); continue; } // rebuilding / replaying
                if (cfg.bot[promptSeat]) { send(bot.answer(prompt, retry, this, promptSeat)); continue; }
                // nothing to chain: pass for the player instead of asking (as EDOPro's client does)
                if (prompt.type == Ocg.MSG_SELECT_CHAIN && prompt.selects.isEmpty() && !prompt.forced && !retry) { send(Resp.chain(-1)); continue; }
                break; // a person must answer
            }
        }
        version++;
    }

    private void send(Resp r) { sendRaw(r.bytes); }
    private void sendRaw(byte[] b) { selectHint = 0; wires.add(b); lib.OCG_DuelSetResponse(handle, b, b.length); }

    /** A person's answer. Returns false when the engine refused it (asked again). */
    public boolean respond(int seat, Resp r) {
        if (winner >= 0 || prompt == null || promptSeat != seat || cfg.replay) return false;
        int before = wires.size();
        changed = false;
        send(r);
        retry = false;
        run();
        if (retry) return false;
        // nothing happened yet (e.g. asked for a zone after choosing a card): this answer can be taken back
        boolean quiet = !changed && wires.size() == before + 1 && winner < 0 && prompt != null && promptSeat == seat;
        if (quiet) undoStack.add(new int[]{seat, before}); else undoStack.clear();
        return true;
    }

    /** A player gives up (or left): the other one wins. */
    public void forfeit(int seat) {
        if (winner >= 0) return;
        winner = 1 - seat; prompt = null;
        addLog(cfg.names[seat] + " gives up — " + cfg.names[1 - seat] + " wins!");
        version++;
    }

    public boolean canUndo(int seat) {
        return !undoStack.isEmpty() && undoStack.get(undoStack.size() - 1)[0] == seat && winner < 0 && prompt != null && promptSeat == seat;
    }

    /** Takes back the player's last answer while it has changed nothing yet. */
    public boolean undo(int seat) {
        if (!canUndo(seat)) return false;
        int[] top = undoStack.remove(undoStack.size() - 1);
        rebuild(top[1]);
        version++;
        return true;
    }

    /** Replay mode: the next saved answer, given before the core continues (as a player's would be). */
    public void replayAnswer(byte[] wire) {
        if (queue == null) return;
        queue.add(wire);
        if (prompt != null && winner < 0) sendRaw(queue.poll());
        run();
    }
    public int logCount() { return logCount; }
    public int feedSeq() { return feedSeq; }

    /** Everything needed to play this duel again. */
    public ReplayData replayData() {
        ReplayData d = new ReplayData();
        d.seed = seed.clone(); d.firstPlayer = cfg.firstPlayer; d.names = cfg.names.clone();
        d.cards = setup.stream().map(int[]::clone).toArray(int[][]::new);
        d.wires = wires.stream().map(w -> java.util.Base64.getEncoder().encodeToString(w)).toArray(String[]::new);
        d.winner = winner; d.turns = turn; d.at = System.currentTimeMillis();
        return d;
    }

    private Bot helper;
    /** "Auto": the bot's answer to the person's current question (for questions the screen has no dialog for). */
    public Resp helperAnswer() {
        if (helper == null) helper = new Bot(db, "hard");
        return prompt == null ? null : helper.answer(prompt, retry, this, promptSeat);
    }

    /** Zone answers name the player by seat; the core wants the team. */
    public int[][] zonesForCore(int[][] seatZones) {
        int[][] z = new int[seatZones.length][];
        for (int i = 0; i < z.length; i++) z[i] = new int[]{team(seatZones[i][0]), seatZones[i][1], seatZones[i][2]};
        return z;
    }

    private void emit(String kind, int seat, int code, Msg.Loc from, Msg.Loc to, int amount) {
        feed.add(new Event(++feedSeq, kind, seat, code, from, to, amount));
        if (feed.size() > 120) feed.subList(0, feed.size() - 120).clear();
    }
    private Msg.Loc seatLoc(Msg.Loc l) { return l == null ? null : new Msg.Loc(seat(l.controller()), l.location(), l.sequence(), l.position()); }
    private void addLog(String s) { logCount++; log.add(0, s); if (log.size() > 120) log.remove(log.size() - 1); }
    private String who(int team) { return cfg.names[seat(team)]; }

    private void track(Msg m) {
        switch (m.type) {
            case Ocg.MSG_NEW_TURN -> { turn++; turnPlayer = seat(m.player); addLog("— Turn " + turn + ": " + who(m.player) + " —"); bot.newTurn(); emit("turn", turnPlayer, 0, null, null, turn); }
            case Ocg.MSG_NEW_PHASE -> { phase = m.phase; emit("phase", turnPlayer, 0, null, null, m.phase); }
            case Ocg.MSG_HINT -> { if (m.hintType == Ocg.HINT_SELECTMSG) selectHint = (int) m.hint; }
            case Ocg.MSG_DRAW -> { emit("draw", seat(m.player), 0, null, null, m.codes.length); addLog(who(m.player) + " draws " + m.codes.length); }
            case Ocg.MSG_DAMAGE, Ocg.MSG_PAY_LPCOST -> { lp[seat(m.player)] -= m.amount; emit("lp", seat(m.player), 0, null, null, -m.amount); addLog(who(m.player) + " LP -" + m.amount); }
            case Ocg.MSG_RECOVER -> { lp[seat(m.player)] += m.amount; emit("lp", seat(m.player), 0, null, null, m.amount); addLog(who(m.player) + " LP +" + m.amount); }
            case Ocg.MSG_LPUPDATE -> lp[seat(m.player)] = m.amount;
            case Ocg.MSG_SUMMONING, Ocg.MSG_SPSUMMONING, Ocg.MSG_FLIPSUMMONING -> {
                String how = m.type == Ocg.MSG_SUMMONING ? "Normal Summons" : m.type == Ocg.MSG_SPSUMMONING ? "Special Summons" : "Flip Summons";
                emit("summon", seat(m.card.controller()), m.code, null, seatLoc(m.card), 0);
                addLog(who(m.card.controller()) + " " + how + " " + db.name(m.code));
            }
            case Ocg.MSG_SET -> addLog(who(m.card.controller()) + " Sets a card");
            case Ocg.MSG_CHAINING -> {
                chain.add(new int[]{m.code, seat(m.card.controller())});
                emit("activate", seat(m.card.controller()), m.code, null, seatLoc(m.card), chain.size());
                addLog("Chain " + chain.size() + ": " + who(m.card.controller()) + " activates " + db.name(m.code));
            }
            case Ocg.MSG_CHAIN_SOLVING -> { int[] c = m.chainSize - 1 < chain.size() && m.chainSize > 0 ? chain.get(m.chainSize - 1) : new int[]{0, 0}; emit("resolve", c[1], c[0], null, null, m.chainSize); }
            case Ocg.MSG_CHAIN_NEGATED, Ocg.MSG_CHAIN_DISABLED -> { int[] c = m.chainSize - 1 < chain.size() && m.chainSize > 0 ? chain.get(m.chainSize - 1) : new int[]{0, 0}; emit("negate", c[1], c[0], null, null, m.chainSize); addLog("Chain " + m.chainSize + " is negated"); }
            case Ocg.MSG_CHAIN_END -> chain.clear();
            case Ocg.MSG_MOVE -> {
                boolean pileShuffle = m.from != null && m.to != null && m.from.location() == m.to.location() && (m.to.location() & (Ocg.DECK | Ocg.HAND | Ocg.EXTRA | Ocg.GRAVE | Ocg.REMOVED)) != 0;
                if (!pileShuffle) emit("move", seat(m.to != null ? m.to.controller() : 0), m.code, seatLoc(m.from), seatLoc(m.to), 0);
                if (m.to != null && m.to.location() == Ocg.GRAVE && m.from != null && (m.from.location() & (Ocg.MZONE | Ocg.SZONE)) != 0) addLog(db.name(m.code) + " goes to the GY");
                else if (m.to != null && m.to.location() == Ocg.REMOVED) addLog(db.name(m.code) + " is banished");
            }
            case Ocg.MSG_ATTACK -> { emit("attack", seat(m.card.controller()), 0, seatLoc(m.card), seatLoc(m.target), 0); addLog("Attack" + (m.target == null ? " directly" : "")); }
            case Ocg.MSG_BECOME_TARGET -> { for (Msg.Loc l : m.cards) emit("target", seat(l.controller()), 0, null, seatLoc(l), 0); }
            case Ocg.MSG_WIN -> { winner = m.player == 2 ? 2 : seat(m.player); addLog(winner == 2 ? "Draw" : cfg.names[winner] + " wins!"); }
            default -> {}
        }
    }

    // ---------------- table queries ----------------

    /** A card as the engine reports it. */
    public static final class CardState {
        public int code, position, attack, defense, baseAttack, baseDefense, level, rank, link, linkMarker, materials;
        public Map<Integer, Integer> counters = Map.of();
        public boolean faceDown() { return (position & Ocg.FACEDOWN) != 0; }
    }

    private static final int QFLAGS = Ocg.Q_CODE | Ocg.Q_POSITION | Ocg.Q_ATTACK | Ocg.Q_DEFENSE | Ocg.Q_BASE_ATTACK | Ocg.Q_BASE_DEFENSE
            | Ocg.Q_LEVEL | Ocg.Q_RANK | Ocg.Q_OVERLAY_CARD | Ocg.Q_COUNTERS | Ocg.Q_LINK;

    /** All cards in one location of a seat (zones keep their empty slots as null). */
    public List<CardState> query(int seat, int location) {
        OcgNative.QueryInfo q = new OcgNative.QueryInfo();
        q.flags = QFLAGS; q.con = (byte) team(seat); q.loc = location;
        IntByReference len = new IntByReference();
        Pointer p = lib.OCG_DuelQueryLocation(handle, len, q);
        List<CardState> out = new ArrayList<>();
        if (p == null || len.getValue() < 4) return out;
        ByteBuffer b = ByteBuffer.wrap(p.getByteArray(0, len.getValue())).order(ByteOrder.LITTLE_ENDIAN);
        b.getInt(); // total size
        while (b.remaining() >= 2) out.add(readCard(b));
        return out;
    }

    public int count(int seat, int location) { return lib.OCG_DuelQueryCount(handle, (byte) team(seat), location); }

    private static CardState readCard(ByteBuffer b) {
        CardState c = new CardState();
        boolean any = false;
        while (b.remaining() >= 2) {
            int size = b.getShort() & 0xffff;
            if (size == 0) return any ? c : null; // an empty zone
            if (size < 4) break;
            int flag = b.getInt(), body = size - 4, end = b.position() + body;
            if (flag == Ocg.Q_END) break;
            any = true;
            switch (flag) {
                case Ocg.Q_CODE -> c.code = b.getInt();
                case Ocg.Q_POSITION -> c.position = b.getInt();
                case Ocg.Q_ATTACK -> c.attack = b.getInt();
                case Ocg.Q_DEFENSE -> c.defense = b.getInt();
                case Ocg.Q_BASE_ATTACK -> c.baseAttack = b.getInt();
                case Ocg.Q_BASE_DEFENSE -> c.baseDefense = b.getInt();
                case Ocg.Q_LEVEL -> c.level = b.getInt();
                case Ocg.Q_RANK -> c.rank = b.getInt();
                case Ocg.Q_LINK -> { c.link = b.getInt(); c.linkMarker = b.getInt(); }
                case Ocg.Q_OVERLAY_CARD -> c.materials = b.getInt();
                case Ocg.Q_COUNTERS -> { int n = b.getInt(); Map<Integer, Integer> m = new HashMap<>(); for (int i = 0; i < n; i++) { int count = b.getShort() & 0xffff, type = b.getShort() & 0xffff; m.put(type, count); } c.counters = m; }
                default -> {}
            }
            b.position(end); // always continue at the next entry, whatever was read
        }
        return c;
    }

    public Config config() { return cfg; }

    @Override
    public void close() {
        if (handle != null) { lib.OCG_DestroyDuel(handle); handle = null; }
    }
}
