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
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;

/**
 * Card data is not part of the mod. With the player's OK it is downloaded once into
 * &lt;game folder&gt;/duelhub/: the card database and system texts from Project Ignis (EDOPro). It is data only:
 * the card scripts are in the mod file ({@link CardScripts}), and the database is the version that belongs to them. Card pictures come later, one by one ({@link com.duelhub.client.CardImages}).
 */
public final class DataManager {
    public static final String USER_AGENT = "DuelHub-Minecraft-Mod/0.1";
    /** The database version that goes with the card scripts in this mod file; change it together with cardScriptsCommit in build.gradle. */
    private static final String DATA_VERSION = "4eb7152866260086db000741c5de3ed38d0a08d6";
    private static final String CDB_RAW = "https://raw.githubusercontent.com/ProjectIgnis/BabelCDB/" + DATA_VERSION + "/";
    /** The main database plus the newest sets (not Rush / skills / unofficial). */
    private static final List<String> CDBS = List.of("cards.cdb", "release-betb.cdb", "release-dbgv.cdb", "prerelease-27pp.cdb", "prerelease-betb-en.cdb",
            "prerelease-imph-en.cdb", "prerelease-imph.cdb", "prerelease-mvb1.cdb", "prerelease-others.cdb", "prerelease-paso.cdb", "prerelease-rv02.cdb", "prerelease-yac1.cdb");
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
    private volatile boolean outdated;
    private volatile Banlists banlists;

    public DataManager(Path gameDir) {
        this.dir = gameDir.resolve("duelhub");
        this.state = installed() ? State.LOADING : State.MISSING;
    }

    public Path dir() { return dir; }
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

    public boolean installed() { return Files.exists(dir.resolve("data.properties")) && Files.exists(dir.resolve("cards.cdb")); }

    /** The installed database is not the one for this version of the mod: "Update data" brings the right one. */
    public boolean outdated() { return outdated; }
    private boolean checkOutdated() {
        Properties p = new Properties();
        try (var in = Files.newInputStream(dir.resolve("data.properties"))) { p.load(in); } catch (IOException ignored) {}
        return !DATA_VERSION.equals(p.getProperty("version"));
    }

    /** Reads the installed data (off the game thread). */
    public CompletableFuture<Void> loadAsync() {
        state = State.LOADING; step = "loading";
        return CompletableFuture.runAsync(() -> {
            try {
                outdated = checkOutdated();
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
                step = "cards"; for (String f : CDBS) download(CDB_RAW + f, tmp.resolve(f));
                step = "strings"; download(STRINGS, tmp.resolve("strings.conf"));
                try { Banlists.download(dir); } catch (IOException e) { DuelHub.LOG.warn("banlists not downloaded: {}", e.toString()); }
                // swap in the new data
                step = "install";
                try (var old = Files.list(dir)) { for (Path p : old.toList()) if (p.getFileName().toString().endsWith(".cdb")) Files.delete(p); }
                for (String f : CDBS) Files.move(tmp.resolve(f), dir.resolve(f), StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp.resolve("strings.conf"), dir.resolve("strings.conf"), StandardCopyOption.REPLACE_EXISTING);
                deleteTree(dir.resolve("scripts")); // version 0.1.0 kept downloaded scripts here
                Properties p = new Properties();
                p.setProperty("downloaded", Long.toString(System.currentTimeMillis()));
                p.setProperty("version", DATA_VERSION);
                p.setProperty("sources", "Project Ignis BabelCDB, Distribution");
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

    private static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (var s = Files.walk(p)) { for (Path x : s.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) Files.delete(x); }
    }
}
