package com.duelhub.data;

import com.duelhub.DuelHub;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Card data is not part of the mod. With the player's OK it is downloaded once into
 * &lt;game folder&gt;/duelhub/: the card database and the card scripts from Project Ignis (EDOPro),
 * system texts from Project Ignis' client files. Card pictures come later, one by one ({@link com.duelhub.client.CardImages}).
 */
public final class DataManager {
    public static final String USER_AGENT = "DuelHub-Minecraft-Mod/0.1";
    private static final String CDB_LIST = "https://api.github.com/repos/ProjectIgnis/BabelCDB/contents";
    private static final String CDB_RAW = "https://raw.githubusercontent.com/ProjectIgnis/BabelCDB/master/";
    private static final String SCRIPTS_ZIP = "https://codeload.github.com/ProjectIgnis/CardScripts/zip/refs/heads/master";
    private static final String STRINGS = "https://raw.githubusercontent.com/ProjectIgnis/Distribution/master/config/strings.conf";

    public enum State { MISSING, DOWNLOADING, LOADING, READY, FAILED }

    private final Path dir;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private volatile State state;
    private volatile String step = "";
    private volatile long done, total;
    private volatile String error;
    private volatile CardDb cards;
    private volatile Strings strings;
    private volatile int thaiCards;
    private volatile Banlists banlists;

    public DataManager(Path gameDir) {
        this.dir = gameDir.resolve("duelhub");
        this.state = installed() ? State.LOADING : State.MISSING;
    }

    public Path dir() { return dir; }
    public Path scriptsDir() { return dir.resolve("scripts"); }
    public State state() { return state; }
    public String step() { return step; }
    public float progress() { return total > 0 ? Math.min(1f, (float) done / total) : -1f; }
    public String error() { return error; }
    public CardDb cards() { return cards; }
    public Strings strings() { return strings; }
    /** How many cards have Thai text (0 = no Thai file). */
    public int thaiCards() { return thaiCards; }
    /** TCG / OCG lists (empty until downloaded). */
    public Banlists banlists() { return banlists == null ? Banlists.load(dir) : banlists; }

    /** Settings in <game>/duelhub/config.properties (thaiUrl = where to download th-cards.json.gz). */
    public String config(String key) {
        Properties p = new Properties();
        try (var in = Files.newInputStream(dir.resolve("config.properties"))) { p.load(in); } catch (IOException ignored) {}
        String v = p.getProperty(key, "").trim();
        return v.isEmpty() ? null : v;
    }

    public boolean installed() { return Files.exists(dir.resolve("data.properties")) && Files.exists(dir.resolve("cards.cdb")) && Files.exists(scriptsDir().resolve("utility.lua")); }

    /** Reads the installed data (off the game thread). */
    public CompletableFuture<Void> loadAsync() {
        state = State.LOADING; step = "loading";
        return CompletableFuture.runAsync(() -> {
            try {
                CardDb db = CardDb.load(dir);
                thaiCards = db.attachThai(ThaiText.loadCards(dir));
                cards = db;
                strings = Strings.load(dir.resolve("strings.conf"));
                if (!Files.exists(dir.resolve("banlists"))) { try { Banlists.download(dir); } catch (IOException e) { DuelHub.LOG.warn("banlists not downloaded: {}", e.toString()); } }
                banlists = Banlists.load(dir);
                state = State.READY;
            } catch (Exception e) { fail(e); }
        });
    }

    /** Downloads (or updates) everything, then loads it. */
    public CompletableFuture<Void> downloadAsync() {
        state = State.DOWNLOADING; error = null;
        return CompletableFuture.runAsync(() -> {
            try {
                Files.createDirectories(dir);
                Path tmp = Files.createDirectories(dir.resolve("download"));
                // card databases: the main one plus the newest sets (not Rush / skills / unofficial)
                step = "cards"; List<String> cdbs = new ArrayList<>(List.of("cards.cdb"));
                try {
                    Matcher mm = Pattern.compile("\"name\"\\s*:\\s*\"((?:release|prerelease)-[^\"]+\\.cdb)\"").matcher(get(CDB_LIST));
                    while (mm.find()) if (!mm.group(1).contains("rush")) cdbs.add(mm.group(1));
                } catch (IOException listFailed) { DuelHub.LOG.warn("card set list unavailable: {}", listFailed.toString()); }
                for (String f : cdbs) download(CDB_RAW + f, tmp.resolve(f));
                step = "strings"; download(STRINGS, tmp.resolve("strings.conf"));
                try { Banlists.download(dir); } catch (IOException e) { DuelHub.LOG.warn("banlists not downloaded: {}", e.toString()); }
                String thaiUrl = config("thaiUrl");
                if (thaiUrl != null) { // optional: the Thai card texts, from wherever the player keeps them
                    step = "thai";
                    try { download(thaiUrl, tmp.resolve(ThaiText.FILE)); Files.move(tmp.resolve(ThaiText.FILE), dir.resolve(ThaiText.FILE), StandardCopyOption.REPLACE_EXISTING); }
                    catch (IOException e) { DuelHub.LOG.warn("Thai card texts not downloaded: {}", e.toString()); }
                }
                step = "scripts"; Path zip = tmp.resolve("scripts.zip"); download(SCRIPTS_ZIP, zip);
                step = "unpack"; Path scripts = tmp.resolve("scripts"); unzipScripts(zip, scripts);
                if (!Files.exists(scripts.resolve("utility.lua"))) throw new IOException("the scripts download is incomplete");
                // swap in the new data
                step = "install";
                try (var old = Files.list(dir)) { for (Path p : old.toList()) if (p.getFileName().toString().endsWith(".cdb")) Files.delete(p); }
                for (String f : cdbs) Files.move(tmp.resolve(f), dir.resolve(f), StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp.resolve("strings.conf"), dir.resolve("strings.conf"), StandardCopyOption.REPLACE_EXISTING);
                deleteTree(scriptsDir());
                Files.move(scripts, scriptsDir());
                Files.deleteIfExists(zip);
                Properties p = new Properties();
                p.setProperty("downloaded", Long.toString(System.currentTimeMillis()));
                p.setProperty("sources", "Project Ignis BabelCDB, CardScripts, Distribution");
                try (var out = Files.newOutputStream(dir.resolve("data.properties"))) { p.store(out, "Duel Hub card data"); }
                deleteTree(tmp);
            } catch (Exception e) { fail(e); return; }
            loadAsync().join();
        });
    }

    private void fail(Exception e) {
        DuelHub.LOG.error("Duel Hub card data", e);
        error = e.getMessage() == null ? e.toString() : e.getMessage();
        state = State.FAILED;
    }

    private String get(String url) throws IOException {
        try {
            HttpResponse<String> r = http.send(req(url), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) throw new IOException(url + " -> HTTP " + r.statusCode());
            return r.body();
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
    }

    private static HttpRequest req(String url) {
        return HttpRequest.newBuilder(URI.create(url)).header("User-Agent", USER_AGENT).timeout(Duration.ofMinutes(5)).GET().build();
    }

    private void download(String url, Path to) throws IOException {
        try {
            HttpResponse<InputStream> r = http.send(req(url), HttpResponse.BodyHandlers.ofInputStream());
            if (r.statusCode() != 200) throw new IOException(url + " -> HTTP " + r.statusCode());
            total = r.headers().firstValueAsLong("content-length").orElse(-1); done = 0;
            try (InputStream in = r.body(); var out = Files.newOutputStream(to)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) { out.write(buf, 0, n); done += n; }
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
    }

    /** Keeps the .lua files of the scripts zip, without its top folder (CardScripts-master/...). */
    private void unzipScripts(Path zip, Path to) throws IOException {
        deleteTree(to);
        Files.createDirectories(to);
        total = Files.size(zip); done = 0;
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String name = e.getName();
                int slash = name.indexOf('/');
                String rel = slash >= 0 ? name.substring(slash + 1) : name;
                done += Math.max(0, e.getCompressedSize());
                if (e.isDirectory() || !rel.endsWith(".lua") || rel.contains("..")) continue;
                Path out = to.resolve(rel).normalize();
                if (!out.startsWith(to)) continue;
                Files.createDirectories(out.getParent());
                Files.copy(z, out, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (var s = Files.walk(p)) { for (Path x : s.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) Files.delete(x); }
    }
}
