package com.duelhub.engine;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * One engine message. Only the messages the mod uses are decoded; every message is length-prefixed,
 * so the others are skipped safely. Field layouts follow ocgcore-wasm's decoder (MIT) for core 11.
 */
public final class Msg {
    public int type, player = -1;
    // card lists of questions
    public List<CardRef> summons, specialSummons, posChanges, monsterSets, spellSets, activates, attacks, selects, selectsMust, unselects;
    public boolean canCancel, canFinish, forced, toBp, toEp, toM2;
    public int min, max, count, fieldMask, positions, code, amount, selectMax, chainSize, phase, hintType, reason, counterType;
    public long description, hint;
    public long[] options;
    public Loc from, to, card, target;
    public List<Loc> cards;
    public int[] codes;

    /** A card in a question or event; sequence/position as sent. */
    public static final class CardRef {
        public int code, controller, location, sequence, position, clientMode, amount, releaseParam, count;
        public long description;
        public boolean canDirect;
    }

    /** loc_info: controller, location, sequence, position (or overlay sequence). */
    public record Loc(int controller, int location, int sequence, int position) {
        boolean empty() { return controller == 0 && location == 0 && sequence == 0 && position == 0; }
    }

    /** Splits the engine's message buffer ([u32 length][type byte, payload...]...) into messages. */
    public static List<Msg> parseAll(byte[] data) {
        List<Msg> out = new ArrayList<>();
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        while (b.remaining() >= 4) {
            int len = b.getInt();
            if (len <= 0 || len > b.remaining()) break;
            ByteBuffer m = b.slice(b.position(), len).order(ByteOrder.LITTLE_ENDIAN);
            b.position(b.position() + len);
            try {
                Msg msg = parse(m);
                if (msg != null) out.add(msg);
            } catch (RuntimeException bad) { /* a message we read wrongly: skip it, the next one starts at its own length */ }
        }
        return out;
    }

    private static int u8(ByteBuffer b) { return b.get() & 0xff; }
    private static int u16(ByteBuffer b) { return b.getShort() & 0xffff; }
    private static Loc loc(ByteBuffer b) {
        int c = u8(b), l = u8(b), s = b.getInt(), p = b.getInt();
        return (l & Ocg.OVERLAY) != 0 ? new Loc(c, l & ~Ocg.OVERLAY, s, Ocg.FACEUP_ATTACK) : new Loc(c, l, s, p);
    }
    private static CardRef ref(int code, Loc l) {
        CardRef r = new CardRef(); r.code = code; r.controller = l.controller(); r.location = l.location(); r.sequence = l.sequence(); r.position = l.position(); return r;
    }
    /** code, controller (u8), location (u8), sequence (u32 or u8). */
    private static CardRef short4(ByteBuffer b, boolean seq8) {
        CardRef r = new CardRef(); r.code = b.getInt(); r.controller = u8(b); r.location = u8(b); r.sequence = seq8 ? u8(b) : b.getInt(); return r;
    }
    private interface Item { CardRef read(ByteBuffer b); }
    private static List<CardRef> list(ByteBuffer b, int n, Item f) { List<CardRef> l = new ArrayList<>(n); for (int i = 0; i < n; i++) l.add(f.read(b)); return l; }

    static Msg parse(ByteBuffer b) {
        Msg m = new Msg();
        m.type = u8(b);
        switch (m.type) {
            case Ocg.MSG_RETRY, Ocg.MSG_CHAIN_END -> {}
            case Ocg.MSG_HINT -> { m.hintType = u8(b); m.player = u8(b); m.hint = b.remaining() > 4 ? b.getLong() : b.getInt() & 0xffffffffL; }
            case Ocg.MSG_WIN -> { m.player = u8(b); m.reason = u8(b); }
            case Ocg.MSG_SELECT_BATTLECMD -> {
                m.player = u8(b);
                m.activates = list(b, b.getInt(), x -> { CardRef r = short4(x, false); r.description = x.getLong(); r.clientMode = u8(x); return r; });
                m.attacks = list(b, b.getInt(), x -> { CardRef r = short4(x, true); r.canDirect = u8(x) != 0; return r; });
                m.toM2 = u8(b) != 0; m.toEp = u8(b) != 0;
            }
            case Ocg.MSG_SELECT_IDLECMD -> {
                m.player = u8(b);
                m.summons = list(b, b.getInt(), x -> short4(x, false));
                m.specialSummons = list(b, b.getInt(), x -> short4(x, false));
                m.posChanges = list(b, b.getInt(), x -> short4(x, true));
                m.monsterSets = list(b, b.getInt(), x -> short4(x, false));
                m.spellSets = list(b, b.getInt(), x -> short4(x, false));
                m.activates = list(b, b.getInt(), x -> { CardRef r = short4(x, false); r.description = x.getLong(); r.clientMode = u8(x); return r; });
                m.toBp = u8(b) != 0; m.toEp = u8(b) != 0;
            }
            case Ocg.MSG_SELECT_EFFECTYN -> { m.player = u8(b); m.code = b.getInt(); m.card = loc(b); m.description = b.getLong(); }
            case Ocg.MSG_SELECT_YESNO -> { m.player = u8(b); m.description = b.getLong(); }
            case Ocg.MSG_SELECT_OPTION -> { m.player = u8(b); int n = u8(b); m.options = new long[n]; for (int i = 0; i < n; i++) m.options[i] = b.getLong(); }
            case Ocg.MSG_SELECT_CARD -> {
                m.player = u8(b); m.canCancel = u8(b) != 0; m.min = b.getInt(); m.max = b.getInt();
                m.selects = list(b, b.getInt(), x -> ref(x.getInt(), loc(x)));
            }
            case Ocg.MSG_SELECT_CHAIN -> {
                m.player = u8(b); m.count = u8(b); m.forced = u8(b) != 0; b.getInt(); b.getInt();
                m.selects = list(b, b.getInt(), x -> { CardRef r = ref(x.getInt(), loc(x)); r.description = x.getLong(); r.clientMode = u8(x); return r; });
            }
            case Ocg.MSG_SELECT_PLACE, Ocg.MSG_SELECT_DISFIELD -> { m.player = u8(b); m.count = u8(b); m.fieldMask = b.getInt(); }
            case Ocg.MSG_SELECT_POSITION -> { m.player = u8(b); m.code = b.getInt(); m.positions = u8(b); }
            case Ocg.MSG_SELECT_TRIBUTE -> {
                m.player = u8(b); m.canCancel = u8(b) != 0; m.min = b.getInt(); m.max = b.getInt();
                m.selects = list(b, b.getInt(), x -> { CardRef r = short4(x, false); r.releaseParam = u8(x); return r; });
            }
            case Ocg.MSG_SORT_CHAIN, Ocg.MSG_SORT_CARD -> {
                m.player = u8(b);
                m.selects = list(b, b.getInt(), x -> { CardRef r = new CardRef(); r.code = x.getInt(); r.controller = u8(x); r.location = x.getInt(); r.sequence = x.getInt(); return r; });
            }
            case Ocg.MSG_SELECT_COUNTER -> {
                m.player = u8(b); m.counterType = u16(b); m.count = u16(b);
                m.selects = list(b, b.getInt(), x -> { CardRef r = short4(x, true); r.count = u16(x); return r; });
            }
            case Ocg.MSG_SELECT_SUM -> {
                m.player = u8(b); m.selectMax = u8(b); m.amount = b.getInt(); m.min = b.getInt(); m.max = b.getInt();
                m.selectsMust = list(b, b.getInt(), x -> { CardRef r = ref(x.getInt(), loc(x)); r.amount = x.getInt(); return r; });
                m.selects = list(b, b.getInt(), x -> { CardRef r = ref(x.getInt(), loc(x)); r.amount = x.getInt(); return r; });
            }
            case Ocg.MSG_SELECT_UNSELECT_CARD -> {
                m.player = u8(b); m.canFinish = u8(b) != 0; m.canCancel = u8(b) != 0; m.min = b.getInt(); m.max = b.getInt();
                m.selects = list(b, b.getInt(), x -> ref(x.getInt(), loc(x)));
                m.unselects = list(b, b.getInt(), x -> ref(x.getInt(), loc(x)));
            }
            case Ocg.MSG_CONFIRM_CARDS -> { m.player = u8(b); m.selects = list(b, b.getInt(), x -> short4(x, false)); }
            case Ocg.MSG_NEW_TURN -> m.player = u8(b);
            case Ocg.MSG_NEW_PHASE -> m.phase = u16(b);
            case Ocg.MSG_MOVE -> { m.code = b.getInt(); m.from = loc(b); m.to = loc(b); }
            case Ocg.MSG_POS_CHANGE -> { m.code = b.getInt(); m.card = new Loc(u8(b), u8(b), u8(b), u8(b)); m.positions = u8(b); }
            case Ocg.MSG_SET, Ocg.MSG_SUMMONING, Ocg.MSG_SPSUMMONING, Ocg.MSG_FLIPSUMMONING -> { m.code = b.getInt(); m.card = loc(b); }
            case Ocg.MSG_CHAINING -> { m.code = b.getInt(); m.card = loc(b); u8(b); u8(b); b.getInt(); m.description = b.getLong(); m.chainSize = b.getInt(); }
            case Ocg.MSG_CHAIN_SOLVING, Ocg.MSG_CHAIN_SOLVED, Ocg.MSG_CHAIN_NEGATED, Ocg.MSG_CHAIN_DISABLED -> m.chainSize = u8(b);
            case Ocg.MSG_BECOME_TARGET -> { int n = b.getInt(); m.cards = new ArrayList<>(n); for (int i = 0; i < n; i++) m.cards.add(loc(b)); }
            case Ocg.MSG_DRAW -> { m.player = u8(b); int n = b.getInt(); m.codes = new int[n]; for (int i = 0; i < n; i++) { m.codes[i] = b.getInt(); b.getInt(); } }
            case Ocg.MSG_DAMAGE, Ocg.MSG_RECOVER, Ocg.MSG_PAY_LPCOST -> { m.player = u8(b); m.amount = b.getInt(); }
            case Ocg.MSG_LPUPDATE -> { m.player = u8(b); m.amount = b.getInt(); }
            case Ocg.MSG_ATTACK -> { m.card = loc(b); Loc t = loc(b); m.target = t.empty() ? null : t; }
            case Ocg.MSG_TOSS_COIN, Ocg.MSG_TOSS_DICE -> { m.player = u8(b); int n = u8(b); m.codes = new int[n]; for (int i = 0; i < n; i++) m.codes[i] = u8(b); }
            case Ocg.MSG_ROCK_PAPER_SCISSORS -> m.player = u8(b);
            case Ocg.MSG_ANNOUNCE_RACE -> { m.player = u8(b); m.count = u8(b); m.hint = b.getLong(); }
            case Ocg.MSG_ANNOUNCE_ATTRIB -> { m.player = u8(b); m.count = u8(b); m.hint = u8(b); }
            case Ocg.MSG_ANNOUNCE_CARD, Ocg.MSG_ANNOUNCE_NUMBER -> { m.player = u8(b); int n = u8(b); m.options = new long[n]; for (int i = 0; i < n; i++) m.options[i] = b.getLong(); }
            default -> { return m; } // not decoded: only its type is known
        }
        return m;
    }
}
