package com.duelhub.data;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * New cards: EDOPro first adds them as pre-release cards with temporary codes (100000000+) and its own
 * names, while decks from YGOPRODeck use the official passcode. This matches the two (same kind of card,
 * same ATK / DEF / Level, and the same name or a shared distinctive word), like the website does, and keeps
 * the result in &lt;game&gt;/duelhub/official-map.json: official passcode -> [engine code, official name].
 */
public final class OfficialMap {
    private static final Gson GSON = new Gson();
    private static final Set<String> STOP = Set.of("the", "of", "and", "with", "from", "card", "cards", "dragon", "monster", "spell", "trap", "sun", "god", "gods");

    /** What YGOPRODeck says about a card. */
    public record Official(int id, String name, String type, Integer atk, Integer def, Integer level) {}

    private static Set<String> words(String name) {
        return java.util.Arrays.stream(name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]+", " ").split(" "))
                .filter(w -> w.length() >= 4 && !STOP.contains(w)).collect(Collectors.toSet());
    }

    /** Matches official cards the database does not know to its pre-release cards. Returns official -> engine. */
    public static Map<Integer, Integer> match(Collection<Official> officials, CardDb db) {
        List<CardDb.Card> pre = db.all().stream().filter(c -> c.code >= 100000000 && c.code < 200000000 && !c.original).toList();
        Set<Integer> used = new HashSet<>();
        for (CardDb.Card c : pre) if (c.officialCode != 0) used.add(c.code);
        Map<Integer, Integer> out = new HashMap<>();
        for (Official o : officials) {
            if (o.type() == null || db.has(o.id()) || o.type().contains("Token") || o.type().contains("Skill")) continue;
            char k = o.type().contains("Monster") ? 'm' : o.type().contains("Spell") ? 's' : 't';
            Set<String> ow = words(o.name());
            CardDb.Card best = null; int bestScore = 0; boolean tie = false;
            for (CardDb.Card p : pre) {
                if (used.contains(p.code)) continue;
                char pk = (p.type & 1) != 0 ? 'm' : (p.type & 2) != 0 ? 's' : 't';
                if (pk != k) continue;
                if (k == 'm') {
                    if (o.atk() == null || p.atk != o.atk()) continue;
                    if ((p.type & 0x4000000) == 0 && (o.def() == null || p.def != o.def())) continue;
                    if (o.level() != null && p.level() != o.level()) continue;
                }
                int score = p.name.equalsIgnoreCase(o.name()) ? 100 : 0;
                if (score == 0) for (String w : words(p.name)) if (ow.contains(w)) score++;
                if (k != 'm' && score < 2) continue; // Spells / Traps have no stats to compare: the name must match
                if (score > bestScore) { best = p; bestScore = score; tie = false; } else if (score > 0 && score == bestScore) tie = true;
            }
            if (best != null && bestScore > 0 && !tie) { out.put(o.id(), best.code); used.add(best.code); }
        }
        return out;
    }

    // ---------------------------------------------------------------- saved matches

    public static Map<Integer, Object[]> load(Path dir) {
        Path f = dir.resolve("official-map.json");
        Map<Integer, Object[]> out = new HashMap<>();
        try {
            if (Files.exists(f)) {
                Map<String, List<Object>> raw = GSON.fromJson(Files.readString(f), new TypeToken<Map<String, List<Object>>>() {}.getType());
                if (raw != null) for (var e : raw.entrySet()) out.put(Integer.parseInt(e.getKey()), new Object[]{((Number) e.getValue().get(0)).intValue(), e.getValue().get(1)});
            }
        } catch (IOException | RuntimeException ignored) {}
        return out;
    }

    /** Adds matches (with the official names) to the saved file and to the loaded database. */
    public static void save(Path dir, CardDb db, Map<Integer, Integer> matches, Map<Integer, String> names) {
        Map<Integer, Object[]> all = load(dir);
        for (var e : matches.entrySet()) all.put(e.getKey(), new Object[]{e.getValue(), names.getOrDefault(e.getKey(), db.name(e.getValue()))});
        Map<String, List<Object>> raw = new HashMap<>();
        for (var e : all.entrySet()) raw.put(Integer.toString(e.getKey()), List.of(e.getValue()[0], e.getValue()[1]));
        try { Files.createDirectories(dir); Files.writeString(dir.resolve("official-map.json"), GSON.toJson(raw)); } catch (IOException ignored) {}
        db.attachOfficial(all);
    }

    /** Asks YGOPRODeck about some passcodes (one request) and matches the ones the database lacks. */
    public static int lookup(Path dir, CardDb db, Collection<Integer> codes) throws IOException {
        List<Integer> ask = codes.stream().filter(c -> !db.has(db.toEngine(c))).distinct().limit(60).toList();
        if (ask.isEmpty()) return 0;
        String url = "https://db.ygoprodeck.com/api/v7/cardinfo.php?id=" + ask.stream().map(String::valueOf).collect(Collectors.joining(","));
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpResponse<String> r;
        try { r = http.send(HttpRequest.newBuilder(URI.create(url)).header("User-Agent", DataManager.USER_AGENT).timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofString()); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
        if (r.statusCode() != 200) return 0; // YGOPRODeck answers 400 when none of the ids exist
        JsonArray data = GSON.fromJson(r.body(), JsonObject.class).getAsJsonArray("data");
        List<Official> found = new ArrayList<>();
        Map<Integer, String> names = new HashMap<>();
        for (JsonElement el : data) {
            JsonObject o = el.getAsJsonObject();
            Official of = new Official(o.get("id").getAsInt(), o.get("name").getAsString(), o.has("type") ? o.get("type").getAsString() : null,
                    num(o, "atk"), num(o, "def"), num(o, "level"));
            found.add(of); names.put(of.id(), of.name());
        }
        Map<Integer, Integer> m = match(found, db);
        if (!m.isEmpty()) save(dir, db, m, names);
        return m.size();
    }
    private static Integer num(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsInt() : null; }
}
