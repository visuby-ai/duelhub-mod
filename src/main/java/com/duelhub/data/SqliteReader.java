package com.duelhub.data;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Just enough of the SQLite file format to read whole tables of a small database (cards.cdb):
 * table b-trees, records and overflow pages. Read-only, no SQL, no indexes; pure Java, no native code.
 */
public final class SqliteReader {
    private final ByteBuffer db;
    private final int pageSize, usable;

    public SqliteReader(Path file) throws IOException {
        byte[] all = Files.readAllBytes(file);
        if (all.length < 100 || !new String(all, 0, 15, StandardCharsets.US_ASCII).equals("SQLite format 3")) throw new IOException("not an SQLite database: " + file.getFileName());
        db = ByteBuffer.wrap(all).order(ByteOrder.BIG_ENDIAN);
        int ps = db.getShort(16) & 0xffff;
        pageSize = ps == 1 ? 65536 : ps;
        usable = pageSize - (db.get(20) & 0xff);
    }

    /** A row: rowid and column values (Long, Double, String, byte[] or null). */
    public record Row(long rowid, Object[] values) {
        public long num(int i) { Object v = i < values.length ? values[i] : null; return v instanceof Number n ? n.longValue() : 0; }
        public String text(int i) { Object v = i < values.length ? values[i] : null; return v == null ? "" : v instanceof byte[] b ? new String(b, StandardCharsets.UTF_8) : v.toString(); }
    }

    /** Root page of a table, from sqlite_master (page 1). */
    public int rootPage(String table) {
        int[] found = {0};
        scan(1, r -> { if ("table".equals(r.text(0)) && table.equalsIgnoreCase(r.text(1))) found[0] = (int) r.num(3); });
        return found[0];
    }

    public void forEachRow(String table, Consumer<Row> f) throws IOException {
        int root = rootPage(table);
        if (root == 0) throw new IOException("table not found: " + table);
        scan(root, f);
    }

    private int pageOffset(int page) { return (page - 1) * pageSize; }

    private void scan(int page, Consumer<Row> f) {
        int base = pageOffset(page), hdr = page == 1 ? base + 100 : base;
        int kind = db.get(hdr) & 0xff, cells = db.getShort(hdr + 3) & 0xffff;
        int ptrs = hdr + (kind == 0x05 ? 12 : 8);
        if (kind == 0x05) { // interior table page: children in order, then the right-most child
            for (int i = 0; i < cells; i++) scan(db.getInt(base + (db.getShort(ptrs + 2 * i) & 0xffff)), f);
            scan(db.getInt(hdr + 8), f);
        } else if (kind == 0x0D) {
            for (int i = 0; i < cells; i++) f.accept(readCell(base + (db.getShort(ptrs + 2 * i) & 0xffff)));
        }
    }

    private long[] varint(int at) { // value, length
        long v = 0;
        for (int i = 0; i < 9; i++) {
            int b = db.get(at + i) & 0xff;
            if (i == 8) return new long[]{(v << 8) | b, 9};
            v = (v << 7) | (b & 0x7f);
            if ((b & 0x80) == 0) return new long[]{v, i + 1};
        }
        return new long[]{v, 9};
    }

    private Row readCell(int at) {
        long[] p = varint(at); at += (int) p[1];
        long[] r = varint(at); at += (int) r[1];
        byte[] payload = payload(at, (int) p[0]);
        return new Row(r[0], record(payload, r[0]));
    }

    private byte[] payload(int at, int size) {
        int x = usable - 35, local;
        if (size <= x) local = size;
        else { int m = ((usable - 12) * 32 / 255) - 23, k = m + ((size - m) % (usable - 4)); local = k <= x ? k : m; }
        byte[] out = new byte[size];
        db.get(at, out, 0, local);
        int done = local, next = local < size ? db.getInt(at + local) : 0;
        while (done < size && next != 0) { // overflow pages: [next page][data]
            int off = pageOffset(next), n = Math.min(usable - 4, size - done);
            db.get(off + 4, out, done, n);
            done += n; next = db.getInt(off);
        }
        return out;
    }

    private static Object[] record(byte[] p, long rowid) {
        ByteBuffer b = ByteBuffer.wrap(p).order(ByteOrder.BIG_ENDIAN);
        int[] pos = {0};
        long hdrSize = vi(p, pos);
        List<Long> types = new ArrayList<>();
        while (pos[0] < hdrSize) types.add(vi(p, pos));
        Object[] out = new Object[types.size()];
        int at = (int) hdrSize;
        for (int i = 0; i < out.length; i++) {
            long t = types.get(i);
            int len = t == 1 ? 1 : t == 2 ? 2 : t == 3 ? 3 : t == 4 ? 4 : t == 5 ? 6 : t == 6 || t == 7 ? 8 : t >= 12 ? (int) ((t - (t % 2 == 0 ? 12 : 13)) / 2) : 0;
            if (t == 0) out[i] = i == 0 ? rowid : null; // an INTEGER PRIMARY KEY is stored as NULL: it is the rowid
            else if (t >= 1 && t <= 6) { long v = 0; for (int k = 0; k < len; k++) v = (v << 8) | (p[at + k] & 0xff); int bits = len * 8; out[i] = bits < 64 ? (v << (64 - bits)) >> (64 - bits) : v; }
            else if (t == 7) out[i] = b.getDouble(at);
            else if (t == 8 || t == 9) out[i] = t - 8;
            else if (t >= 12 && t % 2 == 0) { byte[] blob = new byte[len]; System.arraycopy(p, at, blob, 0, len); out[i] = blob; }
            else if (t >= 13) out[i] = new String(p, at, len, StandardCharsets.UTF_8);
            at += len;
        }
        return out;
    }

    private static long vi(byte[] p, int[] pos) {
        long v = 0;
        for (int i = 0; i < 9; i++) {
            int b = p[pos[0]++] & 0xff;
            if (i == 8) return (v << 8) | b;
            v = (v << 7) | (b & 0x7f);
            if ((b & 0x80) == 0) return v;
        }
        return v;
    }
}
