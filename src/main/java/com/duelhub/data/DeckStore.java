package com.duelhub.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Your decks (&lt;game&gt;/duelhub/decks.json), deck rules, and import / export of deck codes. */
public final class DeckStore {
    public static final class Deck {
        public String id = UUID.randomUUID().toString().substring(0, 8);
        public String name = "New deck";
        public List<Integer> main = new ArrayList<>(), extra = new ArrayList<>(), side = new ArrayList<>();
        public Deck copy() { Deck d = new Deck(); d.id = id; d.name = name; d.main = new ArrayList<>(main); d.extra = new ArrayList<>(extra); d.side = new ArrayList<>(side); return d; }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private final List<Deck> decks = new ArrayList<>();

    public DeckStore(Path dir) {
        this.file = dir.resolve("decks.json");
        try {
            if (Files.exists(file)) {
                List<Deck> l = GSON.fromJson(Files.readString(file), new TypeToken<List<Deck>>() {}.getType());
                if (l != null) decks.addAll(l);
            }
        } catch (IOException | RuntimeException e) { com.duelhub.DuelHub.LOG.warn("decks.json unreadable: {}", e.toString()); }
    }

    public List<Deck> all() { return decks; }
    public Deck get(String id) { for (Deck d : decks) if (d.id.equals(id)) return d; return null; }

    public void put(Deck d) {
        for (int i = 0; i < decks.size(); i++) if (decks.get(i).id.equals(d.id)) { decks.set(i, d.copy()); save(); return; }
        decks.add(d.copy());
        save();
    }
    public void remove(String id) { decks.removeIf(d -> d.id.equals(id)); save(); }

    private void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling("decks.json.tmp");
            Files.writeString(tmp, GSON.toJson(decks));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) { com.duelhub.DuelHub.LOG.error("decks.json not saved", e); }
    }

    // ---------------------------------------------------------------- rules

    /** What is wrong with a deck for dueling (empty = fine). Keys are translation keys with arguments. */
    public static List<String[]> problems(Deck d, CardDb db) {
        List<String[]> out = new ArrayList<>();
        if (d.main.size() < 40 || d.main.size() > 60) out.add(new String[]{"duelhub.deck.mainSize", Integer.toString(d.main.size())});
        if (d.extra.size() > 15) out.add(new String[]{"duelhub.deck.extraSize", Integer.toString(d.extra.size())});
        if (d.side.size() > 15) out.add(new String[]{"duelhub.deck.sideSize", Integer.toString(d.side.size())});
        Map<Integer, Integer> copies = new HashMap<>();
        List<Integer> all = new ArrayList<>(d.main); all.addAll(d.extra); all.addAll(d.side);
        for (int c : all) { CardDb.Card x = db.get(c); copies.merge(x == null ? c : x.root(), 1, Integer::sum); }
        for (var e : copies.entrySet()) if (e.getValue() > 3) out.add(new String[]{"duelhub.deck.copies", db.name(e.getKey()), Integer.toString(e.getValue())});
        for (int c : all) if (!db.has(c)) { out.add(new String[]{"duelhub.deck.unknown", Integer.toString(c)}); break; }
        return out;
    }

    /** Can one more copy go in? (null = yes, else the reason as a translation key) */
    public static String canAdd(Deck d, CardDb.Card c, CardDb db) {
        if (!c.playable()) return "duelhub.deck.notPlayable";
        int root = c.root(), n = 0;
        for (List<Integer> l : List.of(d.main, d.extra, d.side)) for (int x : l) { CardDb.Card y = db.get(x); if ((y == null ? x : y.root()) == root) n++; }
        if (n >= 3) return "duelhub.deck.three";
        if (c.isExtra() ? d.extra.size() >= 15 : d.main.size() >= 60) return "duelhub.deck.full";
        return null;
    }

    // ---------------------------------------------------------------- deck codes

    public record Imported(Deck deck, String format, List<String> unknown) {}

    /** ydke:// links, .ydk file text, or card lists ("3 Pot of Greed", "Pot of Greed x3", passcodes). */
    public static Imported parse(String text, CardDb db) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.length() > 200_000) throw new IllegalArgumentException("empty");
        Deck d = new Deck();
        List<String> unknown = new ArrayList<>();
        String format;
        if (t.regionMatches(true, 0, "ydke://", 0, 7)) {
            format = "ydke";
            String[] parts = t.substring(7).split("!", -1);
            List<List<Integer>> zones = List.of(d.main, d.extra, d.side);
            for (int i = 0; i < Math.min(3, parts.length); i++) {
                byte[] b = Base64.getDecoder().decode(parts[i].replace('-', '+').replace('_', '/'));
                if (b.length % 4 != 0) throw new IllegalArgumentException("bad ydke");
                ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
                while (bb.remaining() >= 4) addCode(zones.get(i), bb.getInt(), db, unknown);
            }
        } else if (Pattern.compile("^(#main|#created|#extra|!side)", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE).matcher(t).find()) {
            format = "ydk";
            List<Integer> zone = d.main;
            for (String raw : t.split("\\r?\\n")) {
                String line = raw.trim();
                if (line.toLowerCase().startsWith("#main")) { zone = d.main; continue; }
                if (line.toLowerCase().startsWith("#extra")) { zone = d.extra; continue; }
                if (line.toLowerCase().startsWith("!side")) { zone = d.side; continue; }
                if (line.matches("\\d{1,10}")) addCode(zone, Integer.parseInt(line), db, unknown);
            }
        } else {
            format = "list";
            List<Integer> zone = d.main;
            Pattern head = Pattern.compile("^(main|extra|side)(?:\\s*deck)?\\s*(?:\\(\\d+\\))?\\s*:?$", Pattern.CASE_INSENSITIVE);
            Pattern lead = Pattern.compile("^(\\d{1,2})\\s*x?\\s+(.+)$", Pattern.CASE_INSENSITIVE), tail = Pattern.compile("^(.+?)\\s+x\\s*(\\d{1,2})$", Pattern.CASE_INSENSITIVE);
            for (String raw : t.split("\\r?\\n")) {
                String line = raw.trim().replaceFirst("^[-*•]\\s*", "");
                if (line.isEmpty()) continue;
                Matcher h = head.matcher(line);
                if (h.matches()) { String z = h.group(1).toLowerCase(); zone = z.equals("extra") ? d.extra : z.equals("side") ? d.side : d.main; continue; }
                int count = 1; String name = line;
                Matcher m = lead.matcher(line);
                if (m.matches()) { count = Integer.parseInt(m.group(1)); name = m.group(2); }
                else if ((m = tail.matcher(line)).matches()) { name = m.group(1); count = Integer.parseInt(m.group(2)); }
                Integer code = name.matches("\\d{4,10}") ? Integer.valueOf(name) : db.byName(name.trim());
                if (code == null) { unknown.add(name.trim()); continue; }
                for (int i = 0; i < Math.min(count, 60); i++) addCode(zone, code, db, unknown);
            }
        }
        // Extra Deck monsters listed in the Main Deck (and the other way) go where they belong
        List<Integer> moveToExtra = new ArrayList<>(), moveToMain = new ArrayList<>();
        for (int c : d.main) { CardDb.Card x = db.get(c); if (x != null && x.isExtra()) moveToExtra.add(c); }
        for (int c : d.extra) { CardDb.Card x = db.get(c); if (x != null && !x.isExtra()) moveToMain.add(c); }
        for (Integer c : moveToExtra) { d.main.remove(c); d.extra.add(c); }
        for (Integer c : moveToMain) { d.extra.remove(c); d.main.add(c); }
        if (d.main.isEmpty() && d.extra.isEmpty()) throw new IllegalArgumentException("no cards");
        return new Imported(d, format, unknown);
    }

    private static void addCode(List<Integer> zone, int code, CardDb db, List<String> unknown) {
        int e = db.toEngine(code);
        if (db.has(e)) zone.add(e); else unknown.add(Integer.toString(code));
    }

    public static String toYdke(Deck d) {
        return "ydke://" + enc(d.main) + "!" + enc(d.extra) + "!" + enc(d.side) + "!";
    }
    private static String enc(List<Integer> l) {
        ByteBuffer b = ByteBuffer.allocate(l.size() * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int c : l) b.putInt(c);
        return Base64.getEncoder().encodeToString(b.array());
    }

    public static String toYdk(Deck d) {
        StringBuilder s = new StringBuilder("#created by Duel Hub\n#main\n");
        for (int c : d.main) s.append(c).append('\n');
        s.append("#extra\n");
        for (int c : d.extra) s.append(c).append('\n');
        s.append("!side\n");
        for (int c : d.side) s.append(c).append('\n');
        return s.toString();
    }

    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
