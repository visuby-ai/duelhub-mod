package com.duelhub.data;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/**
 * The gacha (port of the website's): one pack per real card set (from YGOPRODeck's set lists, downloaded
 * once and turned into &lt;game&gt;/duelhub/packs.json), plus a pack for each original card. Free pulls,
 * the collection is kept in duelhub/gacha.json.
 */
public final class Gacha {
    public static final String[] TIERS = {"N", "R", "SR", "UR"};
    private static final String CARDINFO = "https://db.ygoprodeck.com/api/v7/cardinfo.php?misc=yes";
    private static final int MIN_CARDS = 20;
    private static final double[][] SLOT = {{3, 0.015}, {2, 0.065}, {1, 0.22}, {0, 0.70}}, LAST = {{3, 0.08}, {2, 0.22}, {1, 0.70}};
    private static final double FOIL = 0.10, RAINBOW = 0.02;
    private static final Gson GSON = new Gson();

    public static final class Pack {
        public String id, name, date;
        public boolean original;
        public int cover;
        public int[] codes, tiers; // tier 0..3 = N, R, SR, UR
        public int size() { return codes.length; }
    }
    public record Pull(int code, int tier, String finish, boolean isNew) {}

    /** Owned cards: code -> [copies, foil copies, rainbow copies]. */
    public static final class Collection {
        public Map<Integer, int[]> cards = new HashMap<>();
        public int opened, ur;
    }

    public enum State { MISSING, BUILDING, READY, FAILED }

    private final Path dir;
    private volatile State state;
    private volatile String error;
    private volatile List<Pack> packs = List.of();
    private Collection col = new Collection();
    private final SecureRandom rand = new SecureRandom();

    public Gacha(Path dir, CardDb db) {
        this.dir = dir;
        try { if (Files.exists(dir.resolve("gacha.json"))) { Collection c = GSON.fromJson(Files.readString(dir.resolve("gacha.json")), Collection.class); if (c != null && c.cards != null) col = c; } }
        catch (IOException | RuntimeException e) { com.duelhub.DuelHub.LOG.warn("gacha.json unreadable: {}", e.toString()); }
        state = State.MISSING;
        if (Files.exists(dir.resolve("packs.json"))) {
            try { packs = withOriginals(List.of(GSON.fromJson(Files.readString(dir.resolve("packs.json")), Pack[].class)), db, null); state = State.READY; }
            catch (IOException | RuntimeException e) { state = State.MISSING; }
        }
    }

    public State state() { return state; }
    public String error() { return error; }
    public List<Pack> packs() { return packs; }
    public Collection collection() { return col; }

    // ---------------------------------------------------------------- building the packs

    static int tierOf(String rarity) {
        String r = rarity == null ? "" : rarity.toLowerCase();
        if (r.isEmpty() || r.equals("common") || r.contains("short print") || r.equals("normal parallel rare") || r.equals("duel terminal normal parallel rare")) return 0;
        if (r.equals("rare") || r.equals("duel terminal rare parallel rare") || r.equals("mosaic rare") || r.equals("shatterfoil rare") || r.equals("starfoil rare")) return 1;
        if (r.equals("super rare") || r.equals("super parallel rare") || r.equals("duel terminal super parallel rare")) return 2;
        return 3;
    }

    /** Downloads YGOPRODeck's card list (once, about 25 MB) and builds the packs from its sets. */
    public CompletableFuture<Void> buildAsync(CardDb db) {
        state = State.BUILDING; error = null;
        return CompletableFuture.runAsync(() -> {
            try {
                Path tmp = dir.resolve("cardinfo.json.part");
                HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build();
                HttpResponse<Path> r = http.send(HttpRequest.newBuilder(URI.create(CARDINFO)).header("User-Agent", DataManager.USER_AGENT).timeout(Duration.ofMinutes(5)).GET().build(),
                        HttpResponse.BodyHandlers.ofFile(tmp));
                if (r.statusCode() != 200) throw new IOException("YGOPRODeck: HTTP " + r.statusCode());
                List<ThemeCard> themed = new ArrayList<>();
                List<Pack> built = build(tmp, dir, db, themed);
                Files.deleteIfExists(tmp);
                Files.writeString(dir.resolve("packs.tmp"), GSON.toJson(built));
                Files.move(dir.resolve("packs.tmp"), dir.resolve("packs.json"), StandardCopyOption.REPLACE_EXISTING);
                Files.writeString(dir.resolve("packs-theme.json"), GSON.toJson(themed));
                packs = withOriginals(built, db, themed);
                state = State.READY;
            } catch (Exception e) {
                com.duelhub.DuelHub.LOG.error("Duel Hub gacha packs", e);
                error = e.getMessage() == null ? e.toString() : e.getMessage();
                state = State.FAILED;
            }
        });
    }

    record ThemeCard(int code, int views) {}
    private static final Pattern THEME = Pattern.compile("\\b(ice|icy|frost|frozen|freez\\w*|blizzard|snow\\w*|glacier|arctic|polar|winter|cryst\\w*|cold)\\b", Pattern.CASE_INSENSITIVE);

    private static Integer skipNull(JsonReader in) throws IOException { in.skipValue(); return null; }

    private static void addCard(Map<String, Object[]> sets, List<ThemeCard> themed, int id, String name, List<String[]> cs, String date, int views) {
        if (THEME.matcher(name).find() && !cs.isEmpty()) themed.add(new ThemeCard(id, views));
        for (String[] s : cs) {
            if (s[0] == null) continue;
            Object[] e = sets.computeIfAbsent(s[0], k -> new Object[]{s[1] == null ? "" : s[1].split("-")[0], new LinkedHashMap<Integer, Integer>(), ""});
            @SuppressWarnings("unchecked") Map<Integer, Integer> m = (Map<Integer, Integer>) e[1];
            m.merge(id, tierOf(s[2]), Math::max);
            if (date.compareTo((String) e[2]) > 0) e[2] = date;
        }
    }

    /** Streams the big JSON (no 25 MB tree in memory): set name -> best tier per card. */
    static List<Pack> build(Path file, CardDb db, List<ThemeCard> themed) throws IOException { return build(file, null, db, themed); }
    /** mapDir: where to remember pre-release matches (null: only in this database). */
    static List<Pack> build(Path file, Path mapDir, CardDb db, List<ThemeCard> themed) throws IOException {
        Map<String, Object[]> sets = new LinkedHashMap<>(); // name -> {code, Map<code,tier>, date}
        List<Object[]> later = new ArrayList<>(); // cards the database lacks: maybe pre-release cards {Official, sets, date, views}
        try (JsonReader in = new JsonReader(new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
            in.beginObject();
            while (in.hasNext()) {
                if (!in.nextName().equals("data")) { in.skipValue(); continue; }
                in.beginArray();
                while (in.hasNext()) {
                    int id = 0, views = 0; String type = "", name = "", date = ""; Integer atk = null, def = null, level = null;
                    List<String[]> cs = new ArrayList<>();
                    in.beginObject();
                    while (in.hasNext()) {
                        switch (in.nextName()) {
                            case "id" -> id = in.nextInt();
                            case "type" -> type = in.nextString();
                            case "name" -> name = in.nextString();
                            case "atk" -> atk = in.peek() == JsonToken.NUMBER ? Integer.valueOf(in.nextInt()) : skipNull(in);
                            case "def" -> def = in.peek() == JsonToken.NUMBER ? Integer.valueOf(in.nextInt()) : skipNull(in);
                            case "level" -> level = in.peek() == JsonToken.NUMBER ? Integer.valueOf(in.nextInt()) : skipNull(in);
                            case "card_sets" -> { in.beginArray(); while (in.hasNext()) { String[] s = new String[3]; in.beginObject(); while (in.hasNext()) { switch (in.nextName()) { case "set_name" -> s[0] = in.nextString(); case "set_code" -> s[1] = in.nextString(); case "set_rarity" -> s[2] = in.nextString(); default -> in.skipValue(); } } in.endObject(); cs.add(s); } in.endArray(); }
                            case "misc_info" -> { in.beginArray(); boolean first = true; while (in.hasNext()) { in.beginObject(); while (in.hasNext()) { String k = in.nextName(); if (first && (k.equals("tcg_date") || k.equals("ocg_date")) && in.peek() == JsonToken.STRING) { String v = in.nextString(); if (date.isEmpty() || k.equals("tcg_date")) date = v; } else if (first && k.equals("views") && in.peek() == JsonToken.NUMBER) views = in.nextInt(); else in.skipValue(); } in.endObject(); first = false; } in.endArray(); }
                            default -> in.skipValue();
                        }
                    }
                    in.endObject();
                    if (type.equals("Skill Card") || type.equals("Token")) continue;
                    if (!db.has(db.toEngine(id))) { later.add(new Object[]{new OfficialMap.Official(id, name, type, atk, def, level), cs, date, views}); continue; }
                    addCard(sets, themed, db.toEngine(id), name, cs, date, views);
                }
                in.endArray();
            }
            in.endObject();
        }
        // new cards EDOPro has under pre-release codes: match them, remember the matches, and put them in their packs
        List<OfficialMap.Official> off = new ArrayList<>(); Map<Integer, String> names = new HashMap<>();
        for (Object[] l : later) { OfficialMap.Official o = (OfficialMap.Official) l[0]; off.add(o); names.put(o.id(), o.name()); }
        Map<Integer, Integer> matched = OfficialMap.match(off, db);
        if (!matched.isEmpty() && mapDir != null) OfficialMap.save(mapDir, db, matched, names);
        else if (!matched.isEmpty()) { Map<Integer, Object[]> m = new HashMap<>(); matched.forEach((o, e) -> m.put(o, new Object[]{e, names.get(o)})); db.attachOfficial(m); }
        for (Object[] l : later) {
            OfficialMap.Official o = (OfficialMap.Official) l[0];
            int e = db.toEngine(o.id());
            @SuppressWarnings("unchecked") List<String[]> cs = (List<String[]>) l[1];
            if (db.has(e)) addCard(sets, themed, e, o.name(), cs, (String) l[2], (Integer) l[3]);
        }
        List<Pack> out = new ArrayList<>();
        Map<String, Integer> seen = new HashMap<>();
        for (var en : sets.entrySet()) {
            @SuppressWarnings("unchecked") Map<Integer, Integer> m = (Map<Integer, Integer>) en.getValue()[1];
            if (m.size() < MIN_CARDS) continue;
            Pack p = new Pack();
            p.name = en.getKey();
            String code = (String) en.getValue()[0];
            p.id = code.isEmpty() ? p.name.replaceAll("\\W+", "") : code;
            int n = seen.merge(p.id, 1, Integer::sum);
            if (n > 1) p.id += "-" + n;
            p.date = (String) en.getValue()[2];
            p.codes = m.keySet().stream().mapToInt(Integer::intValue).toArray();
            p.tiers = m.values().stream().mapToInt(Integer::intValue).toArray();
            int best = 0; for (int i = 1; i < p.tiers.length; i++) if (p.tiers[i] > p.tiers[best]) best = i;
            p.cover = p.codes[best];
            out.add(p);
        }
        out.sort(Comparator.comparing((Pack p) -> p.date == null ? "" : p.date).reversed().thenComparing(p -> p.name));
        return out;
    }

    /** Original cards' packs first: the card is the only UR, filled with ice / frost themed cards (as on the website). */
    private List<Pack> withOriginals(List<Pack> base, CardDb db, List<ThemeCard> themed) {
        if (themed == null) {
            try { themed = Files.exists(dir.resolve("packs-theme.json")) ? List.of(GSON.fromJson(Files.readString(dir.resolve("packs-theme.json")), ThemeCard[].class)) : List.of(); }
            catch (IOException | RuntimeException e) { themed = List.of(); }
        }
        List<ThemeCard> fill = new ArrayList<>(themed);
        fill.sort(Comparator.comparingInt(ThemeCard::views).reversed());
        if (fill.size() > 39) fill = fill.subList(0, 39);
        List<Pack> out = new ArrayList<>();
        for (CardDb.Card c : db.all()) {
            if (!c.original || c.packId == null) continue;
            Pack p = new Pack();
            p.id = c.packId; p.name = c.packName; p.date = "9999-12-31"; p.original = true; p.cover = c.code;
            p.codes = new int[fill.size() + 1]; p.tiers = new int[fill.size() + 1];
            p.codes[0] = c.code; p.tiers[0] = 3;
            for (int i = 0; i < fill.size(); i++) { p.codes[i + 1] = fill.get(i).code(); p.tiers[i + 1] = i < 6 ? 2 : i < 18 ? 1 : 0; }
            out.add(p);
        }
        out.addAll(base);
        return out;
    }

    // ---------------------------------------------------------------- pulling

    private int pick(double[][] table) {
        double x = rand.nextDouble();
        for (double[] t : table) { if (x < t[1]) return (int) t[0]; x -= t[1]; }
        return (int) table[table.length - 1][0];
    }

    /** Opens one pack: 8 cards (the last one at least Rare), saved to the collection. */
    public List<Pull> open(Pack p) {
        List<List<Integer>> by = new ArrayList<>();
        for (int t = 0; t < 4; t++) by.add(new ArrayList<>());
        for (int i = 0; i < p.codes.length; i++) by.get(p.tiers[i]).add(p.codes[i]);
        List<Pull> out = new ArrayList<>();
        for (int k = 0; k < 8; k++) {
            int want = pick(k < 7 ? SLOT : LAST), t = 0;
            outer:
            for (int d = 0; d < 4; d++) for (int j : new int[]{want - d, want + d}) if (j >= 0 && j < 4 && !by.get(j).isEmpty()) { t = j; break outer; }
            List<Integer> list = by.get(t);
            int code = list.get(rand.nextInt(list.size()));
            double x = rand.nextDouble();
            String finish = t != 0 && x < RAINBOW ? "rainbow" : x < RAINBOW + FOIL ? "foil" : "";
            int[] c = col.cards.computeIfAbsent(code, kk -> new int[3]);
            boolean isNew = c[0] == 0;
            c[0]++; if (finish.equals("foil")) c[1]++; if (finish.equals("rainbow")) c[2]++;
            if (t == 3) col.ur++;
            out.add(new Pull(code, t, finish, isNew));
        }
        col.opened++;
        save();
        return out;
    }

    public int owned(Pack p) { int n = 0; for (int c : p.codes) { int[] x = col.cards.get(c); if (x != null && x[0] > 0) n++; } return n; }

    private void save() {
        try { Files.writeString(dir.resolve("gacha.json.tmp"), GSON.toJson(col)); Files.move(dir.resolve("gacha.json.tmp"), dir.resolve("gacha.json"), StandardCopyOption.REPLACE_EXISTING); }
        catch (IOException e) { com.duelhub.DuelHub.LOG.error("gacha.json not saved", e); }
    }
}
