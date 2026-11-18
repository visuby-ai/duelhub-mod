package com.duelhub.data;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** TCG / OCG Forbidden &amp; Limited lists (EDOPro's lflist.conf files from Project Ignis), kept in duelhub/banlists. */
public final class Banlists {
    public static final String[][] SOURCES = {{"TCG", "0TCG.lflist.conf"}, {"OCG", "OCG.lflist.conf"}};
    private static final String URL = "https://raw.githubusercontent.com/ProjectIgnis/LFLists/master/";

    public record List_(String id, String title, Map<Integer, Integer> limits) {
        public int limit(int code) { Integer n = limits.get(code); return n == null ? 3 : n; }
    }

    private final Map<String, List_> lists = new LinkedHashMap<>();

    public static Banlists load(Path dir) {
        Banlists b = new Banlists();
        for (String[] s : SOURCES) {
            Path f = dir.resolve("banlists").resolve(s[1]);
            if (!Files.exists(f)) continue;
            try {
                String title = s[0];
                Map<Integer, Integer> limits = new HashMap<>();
                for (String line : Files.readAllLines(f)) {
                    line = line.trim();
                    if (line.startsWith("!")) { title = line.substring(1).trim(); continue; }
                    if (line.isEmpty() || line.startsWith("#") || line.startsWith("$")) continue;
                    String[] p = line.split("\\s+");
                    if (p.length >= 2 && p[0].matches("\\d+") && p[1].matches("\\d")) limits.put(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
                }
                b.lists.put(s[0], new List_(s[0], title, limits));
            } catch (IOException ignored) {}
        }
        return b;
    }

    /** Downloads the lists (small files). */
    public static void download(Path dir) throws IOException {
        Files.createDirectories(dir.resolve("banlists"));
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();
        for (String[] s : SOURCES) {
            try {
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(URL + s[1])).header("User-Agent", DataManager.USER_AGENT).timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() == 200 && r.body().contains("!")) Files.writeString(dir.resolve("banlists").resolve(s[1]), r.body());
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
        }
    }

    public List_ get(String id) { return id == null ? null : lists.get(id); }
    public java.util.Collection<List_> all() { return lists.values(); }

    /** Cards over the limit: "name (count/limit)" each; empty = fine. Alternate artworks count as the same card. */
    public static List<String> over(List_ list, List<Integer> cards, CardDb db) {
        List<String> out = new ArrayList<>();
        if (list == null) return out;
        Map<Integer, Integer> count = new LinkedHashMap<>();
        for (int c : cards) { CardDb.Card x = db.get(c); count.merge(x == null ? c : x.root(), 1, Integer::sum); }
        for (var e : count.entrySet()) {
            int lim = list.limit(e.getKey());
            if (e.getValue() > lim) out.add(db.name(e.getKey()) + " (" + e.getValue() + "/" + lim + ")");
        }
        return out;
    }
}
