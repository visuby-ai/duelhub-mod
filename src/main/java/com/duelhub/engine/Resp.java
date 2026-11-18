package com.duelhub.engine;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** An answer to an engine question, as the bytes the engine expects (same encoding as ocgcore-wasm). */
public final class Resp {
    public final int type;
    public final byte[] bytes;
    public final String key; // to compare answers (the bot remembers refused ones)

    private Resp(int type, byte[] bytes) { this.type = type; this.bytes = bytes; this.key = type + ":" + Arrays.toString(bytes); }

    private static final class W extends ByteArrayOutputStream {
        W i32(int v) { write(v); write(v >> 8); write(v >> 16); write(v >> 24); return this; }
        W i16(int v) { write(v); write(v >> 8); return this; }
        W i8(int v) { write(v); return this; }
        W u64(long v) { for (int i = 0; i < 8; i++) write((int) (v >> (8 * i))); return this; }
    }

    /** An answer as received from a player's game (the engine itself rejects nonsense). */
    public static Resp raw(byte[] bytes) { if (bytes == null || bytes.length == 0 || bytes.length > 4096) throw new IllegalArgumentException("bad answer"); return new Resp(-1, bytes.clone()); }

    public static Resp idle(int action, int index) { return new Resp(Ocg.R_SELECT_IDLECMD, new W().i32(action | (Math.max(index, 0) << 16)).toByteArray()); }
    public static Resp battle(int action, int index) { return new Resp(Ocg.R_SELECT_BATTLECMD, new W().i32(action | (Math.max(index, 0) << 16)).toByteArray()); }
    public static Resp yesNo(int type, boolean yes) { return new Resp(type, new W().i32(yes ? 1 : 0).toByteArray()); }
    public static Resp option(int index) { return new Resp(Ocg.R_SELECT_OPTION, new W().i32(index).toByteArray()); }
    /** SELECT_CARD / SELECT_TRIBUTE / SELECT_SUM; null = cancel. */
    public static Resp cards(int type, int[] indices) {
        W w = new W();
        if (indices == null) w.i32(-1); else { w.i32(0).i32(indices.length); for (int i : indices) w.i32(i); }
        return new Resp(type, w.toByteArray());
    }
    /** SELECT_UNSELECT_CARD; -1 = finish / cancel. */
    public static Resp unselect(int index) { W w = new W(); if (index < 0) w.i32(-1); else w.i32(1).i32(index); return new Resp(Ocg.R_SELECT_UNSELECT_CARD, w.toByteArray()); }
    /** SELECT_CHAIN; -1 = pass. */
    public static Resp chain(int index) { return new Resp(Ocg.R_SELECT_CHAIN, new W().i32(index).toByteArray()); }
    /** SELECT_PLACE / SELECT_DISFIELD: (player as the core counts it, location, sequence) per zone. */
    public static Resp places(int type, int[][] zones) { W w = new W(); for (int[] z : zones) w.i8(z[0]).i8(z[1]).i8(z[2]); return new Resp(type, w.toByteArray()); }
    public static Resp position(int pos) { return new Resp(Ocg.R_SELECT_POSITION, new W().i32(pos).toByteArray()); }
    public static Resp counters(int[] counts) { W w = new W(); for (int c : counts) w.i16(c); return new Resp(Ocg.R_SELECT_COUNTER, w.toByteArray()); }
    /**
     * SORT_CARD: null = keep the shown order. order[i] = new position of card i. The core reads the plain
     * bytes (no count byte), padded to whole zone triples, exactly as the website's engine sends them.
     */
    public static Resp sort(int[] order) {
        if (order == null) return new Resp(Ocg.R_SORT_CARD, new W().i8(-1).toByteArray());
        W w = new W(); for (int o : order) w.i8(o);
        while (w.size() % 3 != 0) w.i8(0);
        return new Resp(Ocg.R_SELECT_PLACE, w.toByteArray());
    }
    public static Resp race(long races) { return new Resp(Ocg.R_ANNOUNCE_RACE, new W().u64(races).toByteArray()); }
    public static Resp attribute(int attrs) { return new Resp(Ocg.R_ANNOUNCE_ATTRIB, new W().i32(attrs).toByteArray()); }
    public static Resp announceCard(int code) { return new Resp(Ocg.R_ANNOUNCE_CARD, new W().i32(code).toByteArray()); }
    public static Resp number(int index) { return new Resp(Ocg.R_ANNOUNCE_NUMBER, new W().i32(index).toByteArray()); }
    public static Resp rps(int value) { return new Resp(Ocg.R_ROCK_PAPER_SCISSORS, new W().i32(value).toByteArray()); }
}
