package com.duelhub.data;

import com.duelhub.engine.Ocg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Card data from the downloaded cards.cdb (and newer release-*.cdb files), read once. */
public final class CardDb {
    public static final class Card {
        public int code, alias, type, levelRaw, attribute, atk, def, ot;
        /** Lower-case name + text, built once for searching. */
        public String search;
        /** A Duel Hub original card (shipped with the mod), and the gacha pack named after it. */
        public boolean original;
        public String packId, packName;
        public long race, setcode;
        public String name = "", desc = "", descTh;
        /** The text to show: Thai when it exists and Thai is on. */
        public String text(boolean thai) { return thai && descTh != null ? descTh : desc; }
        public String[] strings = new String[16];
        public int level() { return levelRaw & 0xff; }
        public int lscale() { return (levelRaw >> 24) & 0xff; }
        public int rscale() { return (levelRaw >> 16) & 0xff; }
        public boolean isMonster() { return (type & Ocg.TYPE_MONSTER) != 0; }
        /** A real card for decks: OCG/TCG/pre-release, not a token, anime, Rush or skill card. */
        public boolean playable() { return original || (ot & 0x103) != 0 && (ot & 0x228) == 0 && (type & Ocg.TYPE_TOKEN) == 0 && (type & 0x7) != 0; }
        /** Alternate artworks count as the same card for the 3-copies rule. */
        public int root() { return alias != 0 && Math.abs(alias - code) < 20 ? alias : code; }
        public boolean isExtra() { return (type & (Ocg.TYPE_FUSION | Ocg.TYPE_SYNCHRO | Ocg.TYPE_XYZ | Ocg.TYPE_LINK)) != 0; }
        public int linkMarker() { return (type & Ocg.TYPE_LINK) != 0 ? def : 0; }
        /** The picture to show: alternate artworks share their original's text, pictures are per passcode. */
        public int art() { return officialCode != 0 ? officialCode : code; }
        /** For EDOPro pre-release cards matched to a released card: its official passcode (pictures, Thai text). */
        public int officialCode;
    }

    private final Map<Integer, Card> cards = new HashMap<>();
    private final Map<String, Integer> byName = new HashMap<>();
    /** Official passcode -> pre-release engine code (see OfficialMap). */
    private final Map<Integer, Integer> official = new HashMap<>();
    private Map<Integer, String> thai = Map.of();

    public static CardDb load(Path dir) throws IOException {
        CardDb db = new CardDb();
        List<Path> files = new ArrayList<>();
        files.add(dir.resolve("cards.cdb"));
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> p.getFileName().toString().matches("(release|prerelease)-.*\\.cdb") && !p.getFileName().toString().contains("rush")).sorted().forEach(files::add);
        }
        for (Path f : files) if (Files.exists(f)) db.read(f);
        if (db.cards.isEmpty()) throw new IOException("no cards in " + dir);
        db.addOriginals();
        db.attachOfficial(OfficialMap.load(dir));
        return db;
    }

    private void read(Path file) throws IOException {
        SqliteReader r = new SqliteReader(file);
        Map<Long, SqliteReader.Row> texts = new HashMap<>();
        r.forEachRow("texts", row -> texts.put(row.num(0), row));
        // datas: id, ot, alias, setcode, type, atk, def, level, race, attribute, category
        r.forEachRow("datas", row -> {
            int code = (int) row.num(0);
            if (cards.containsKey(code)) return; // the main database wins over newer set files
            Card c = new Card();
            c.code = code; c.ot = (int) row.num(1); c.alias = (int) row.num(2); c.setcode = row.num(3); c.type = (int) row.num(4);
            c.atk = (int) row.num(5); c.def = (int) row.num(6); c.levelRaw = (int) row.num(7); c.race = row.num(8); c.attribute = (int) row.num(9);
            SqliteReader.Row t = texts.get((long) code);
            if (t != null) { c.name = t.text(1); c.desc = t.text(2); for (int i = 0; i < 16; i++) c.strings[i] = t.text(3 + i); }
            c.search = (c.name + "\n" + c.desc).toLowerCase(java.util.Locale.ROOT);
            cards.put(code, c);
            if (!c.name.isEmpty()) { Integer old = byName.get(c.name); if (old == null || (cards.get(old).alias != 0 && c.alias == 0)) byName.put(c.name, code); }
        });
    }

    /** The Duel Hub original cards (data/duelhub/originals.json in the mod). */
    private void addOriginals() {
        try (var in = CardDb.class.getResourceAsStream("/data/duelhub/originals.json")) {
            if (in == null) return;
            var arr = new com.google.gson.Gson().fromJson(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8), com.google.gson.JsonArray.class);
            for (var el : arr) {
                var o = el.getAsJsonObject();
                Card c = new Card();
                c.code = o.get("code").getAsInt(); c.type = o.get("type").getAsInt(); c.levelRaw = o.get("level").getAsInt();
                c.attribute = o.get("attribute").getAsInt(); c.race = o.get("race").getAsLong(); c.atk = o.get("atk").getAsInt(); c.def = o.get("def").getAsInt();
                c.name = o.get("name").getAsString(); c.desc = o.get("desc").getAsString();
                if (o.has("descTh")) c.descTh = o.get("descTh").getAsString();
                var st = o.getAsJsonArray("strings");
                for (int i = 0; i < 16; i++) c.strings[i] = st != null && i < st.size() ? st.get(i).getAsString() : "";
                c.original = true; c.ot = 0x20;
                if (o.has("pack") && o.get("pack").isJsonObject()) { c.packId = o.getAsJsonObject("pack").get("id").getAsString(); c.packName = o.getAsJsonObject("pack").get("name").getAsString(); }
                c.search = (c.name + "\n" + c.desc).toLowerCase(java.util.Locale.ROOT);
                cards.put(c.code, c);
                byName.put(c.name, c.code);
            }
        } catch (IOException | RuntimeException e) { com.duelhub.DuelHub.LOG.warn("original cards unreadable: {}", e.toString()); }
    }

    /** Attaches the Thai texts (by passcode; alternate artworks use their original's). */
    public int attachThai(java.util.Map<Integer, String> th) {
        thai = th;
        int n = 0;
        for (Card c : cards.values()) {
            String t = th.get(c.code);
            if (t == null && c.officialCode != 0) t = th.get(c.officialCode);
            if (t == null && c.alias != 0) t = th.get(c.alias);
            if (t != null && !c.original) { c.descTh = t; n++; }
        }
        return n;
    }

    /** Matched pre-release cards: official passcode -> [engine code, official name]. Uses the official name. */
    public synchronized void attachOfficial(Map<Integer, Object[]> m) {
        for (var e : m.entrySet()) {
            int o = e.getKey(), code = (Integer) e.getValue()[0];
            Card c = cards.get(code);
            if (c == null || cards.containsKey(o)) continue;
            official.put(o, code);
            c.officialCode = o;
            String n = e.getValue()[1] == null ? null : e.getValue()[1].toString();
            if (n != null && !n.isEmpty() && !n.equals(c.name)) {
                if (Integer.valueOf(code).equals(byName.get(c.name))) byName.remove(c.name);
                c.name = n; byName.put(n, code);
                c.search = (c.name + "\n" + c.desc).toLowerCase(java.util.Locale.ROOT);
            }
            if (c.descTh == null) c.descTh = thai.get(o);
        }
    }
    /** A passcode as the engine knows it: official passcodes of pre-release cards become EDOPro's temporary code. */
    public int toEngine(int code) { return cards.containsKey(code) ? code : official.getOrDefault(code, code); }

    public Card get(int code) { return cards.get(code); }
    public boolean has(int code) { return cards.containsKey(code); }
    public String name(int code) { Card c = cards.get(code); return c == null || c.name.isEmpty() ? "#" + code : c.name; }
    /** The original printing of a card name (for bot decks written by name). */
    public Integer byName(String name) { return byName.get(name); }
    public Collection<Card> all() { return Collections.unmodifiableCollection(cards.values()); }
    public int size() { return cards.size(); }
}
