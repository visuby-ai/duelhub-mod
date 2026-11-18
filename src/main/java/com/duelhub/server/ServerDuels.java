package com.duelhub.server;

import com.duelhub.DuelHub;
import com.duelhub.data.CardDb;
import com.duelhub.data.DataManager;
import com.duelhub.data.DeckStore;
import com.duelhub.data.ScriptDir;
import com.duelhub.engine.Duel;
import com.duelhub.engine.DuelSession;
import com.duelhub.engine.Ocg;
import com.duelhub.engine.OcgNative;
import com.duelhub.engine.ReplayData;
import com.duelhub.engine.Resp;
import com.duelhub.net.DuelNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Duels between players, run on the server (or the host's game when a single-player world is opened to LAN),
 * so nobody can see the other's hand. Each duel has its own engine thread; players only receive their side.
 */
public final class ServerDuels {
    private static ServerDuels instance;
    public static synchronized ServerDuels get() { if (instance == null) instance = new ServerDuels(); return instance; }

    private record Invite(UUID from, String fromName, int[] main, int[] extra, long at) {}
    private static final class Game {
        final String id;
        final UUID[] players;
        final String[] names;
        final ExecutorService thread = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "duelhub-server-duel"); t.setDaemon(true); return t; });
        Duel duel;
        boolean over;
        Game(String id, UUID[] p, String[] n) { this.id = id; this.players = p; this.names = n; }
    }

    private final Map<UUID, Invite> invites = new HashMap<>(); // target -> invite
    private final Map<String, Game> games = new HashMap<>();
    private final Map<UUID, String> playing = new HashMap<>();
    private MinecraftServer server;
    private DataManager data;

    public void attach(MinecraftServer s) { this.server = s; }

    /** The server's card data: downloaded once by itself (a dedicated server has nobody to ask). */
    private DataManager data() {
        if (data == null) {
            data = new DataManager(FMLPaths.GAMEDIR.get());
            if (data.installed()) data.loadAsync(); else { DuelHub.LOG.info("Duel Hub: downloading card data for duels between players"); data.downloadAsync(); }
        }
        return data;
    }

    private void notice(ServerPlayer p, String key, String... args) {
        JsonObject m = new JsonObject(); m.addProperty("t", "notice"); m.addProperty("key", key);
        JsonArray a = new JsonArray(); for (String s : args) a.add(s); m.add("args", a);
        DuelNet.send(p, m);
    }

    private static int[] ints(JsonArray a) { int[] r = new int[a == null ? 0 : Math.min(a.size(), 90)]; for (int i = 0; i < r.length; i++) r[i] = a.get(i).getAsInt(); return r; }

    /** A deck the server accepts: known cards, deck rules. */
    private boolean legal(int[] main, int[] extra) {
        CardDb db = data().cards();
        if (db == null) return false;
        DeckStore.Deck d = new DeckStore.Deck();
        for (int c : main) d.main.add(c);
        for (int c : extra) d.extra.add(c);
        return DeckStore.problems(d, db).isEmpty();
    }

    public void handle(ServerPlayer p, JsonObject m) {
        String t = m.get("t").getAsString();
        UUID me = p.getUUID();
        switch (t) {
            case "challenge" -> {
                if (data().state() != DataManager.State.READY) { notice(p, "duelhub.net.notReady"); return; }
                ServerPlayer target = server.getPlayerList().getPlayer(UUID.fromString(m.get("target").getAsString()));
                if (target == null || target == p) { notice(p, "duelhub.net.gone"); return; }
                if (playing.containsKey(target.getUUID())) { notice(p, "duelhub.net.busy", target.getGameProfile().getName()); return; }
                int[] main = ints(m.getAsJsonArray("main")), extra = ints(m.getAsJsonArray("extra"));
                if (!legal(main, extra)) { notice(p, "duelhub.net.badDeck"); return; }
                invites.put(target.getUUID(), new Invite(me, p.getGameProfile().getName(), main, extra, System.currentTimeMillis()));
                JsonObject inv = new JsonObject(); inv.addProperty("t", "invite"); inv.addProperty("from", me.toString()); inv.addProperty("fromName", p.getGameProfile().getName());
                DuelNet.send(target, inv);
                notice(p, "duelhub.net.sent", target.getGameProfile().getName());
            }
            case "reply" -> {
                Invite inv = invites.remove(me);
                if (inv == null || System.currentTimeMillis() - inv.at() > 5 * 60_000) { notice(p, "duelhub.net.expired"); return; }
                ServerPlayer from = server.getPlayerList().getPlayer(inv.from());
                if (from == null) { notice(p, "duelhub.net.gone"); return; }
                if (!m.get("accept").getAsBoolean()) { notice(from, "duelhub.net.declined", p.getGameProfile().getName()); return; }
                int[] main = ints(m.getAsJsonArray("main")), extra = ints(m.getAsJsonArray("extra"));
                if (!legal(main, extra)) { notice(p, "duelhub.net.badDeck"); return; }
                if (playing.containsKey(inv.from()) || playing.containsKey(me)) { notice(p, "duelhub.net.busy", inv.fromName()); return; }
                start(from, p, new int[][]{inv.main(), main}, new int[][]{inv.extra(), extra});
            }
            default -> {
                String id = playing.get(me);
                Game g = id == null ? null : games.get(id);
                if (g == null || g.over) return;
                int seat = g.players[0].equals(me) ? 0 : 1;
                switch (t) {
                    case "answer" -> step(g, d -> d.respond(seat, Resp.raw(Base64.getDecoder().decode(m.get("bytes").getAsString()))));
                    case "places" -> {
                        int type = m.get("type").getAsInt() == Ocg.R_SELECT_DISFIELD ? Ocg.R_SELECT_DISFIELD : Ocg.R_SELECT_PLACE;
                        JsonArray z = m.getAsJsonArray("zones");
                        int[][] zones = new int[Math.min(z.size(), 7)][];
                        for (int i = 0; i < zones.length; i++) { JsonArray a = z.get(i).getAsJsonArray(); int view = a.get(0).getAsInt(); zones[i] = new int[]{view == 0 ? seat : 1 - seat, a.get(1).getAsInt(), a.get(2).getAsInt()}; }
                        step(g, d -> d.respond(seat, Resp.places(type, d.zonesForCore(zones))));
                    }
                    case "auto" -> step(g, d -> { if (d.prompt != null && d.promptSeat == seat) d.respond(seat, d.helperAnswer()); });
                    case "undo" -> step(g, d -> d.undo(seat));
                    case "concede" -> step(g, d -> d.forfeit(seat));
                    default -> {}
                }
            }
        }
    }

    private void start(ServerPlayer a, ServerPlayer b, int[][] main, int[][] extra) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        Game g = new Game(id, new UUID[]{a.getUUID(), b.getUUID()}, new String[]{a.getGameProfile().getName(), b.getGameProfile().getName()});
        games.put(id, g); playing.put(a.getUUID(), id); playing.put(b.getUUID(), id);
        Duel.Config cfg = new Duel.Config();
        cfg.main = main; cfg.extra = extra; cfg.bot = new boolean[]{false, false};
        cfg.firstPlayer = new SecureRandom().nextInt(2); // coin toss
        cfg.names = g.names;
        g.thread.execute(() -> {
            try {
                OcgNative.Lib lib = OcgNative.load(data().dir());
                g.duel = new Duel(lib, data().cards(), new ScriptDir(data().scriptsDir()), cfg);
                g.duel.start();
                publish(g, null);
            } catch (Throwable e) {
                DuelHub.LOG.error("Duel Hub: server duel could not start", e);
                server.execute(() -> { for (UUID u : g.players) { ServerPlayer p = server.getPlayerList().getPlayer(u); if (p != null) notice(p, "duelhub.net.failed", String.valueOf(e.getMessage())); } end(g); });
            }
        });
    }

    private interface Step { void run(Duel d); }
    private void step(Game g, Step s) {
        g.thread.execute(() -> {
            String err = null;
            try { if (g.duel != null && !g.over) s.run(g.duel); }
            catch (RuntimeException e) { err = e.getMessage(); }
            if (g.duel != null) publish(g, err);
        });
    }

    /** Sends each player the table from their side (made on the duel's thread, sent on the server thread). */
    private void publish(Game g, String error) {
        Duel d = g.duel;
        String[] json = new String[2];
        for (int s = 0; s < 2; s++) json[s] = DuelNet.GSON.toJson(DuelSession.build(d, s, false, -1, 0, error));
        ReplayData replay = d.winner >= 0 ? d.replayData() : null;
        server.execute(() -> {
            for (int s = 0; s < 2; s++) {
                ServerPlayer p = server.getPlayerList().getPlayer(g.players[s]);
                if (p == null) continue;
                JsonObject m = new JsonObject(); m.addProperty("t", "state"); m.addProperty("id", g.id); m.addProperty("seat", s);
                m.addProperty("opponent", g.names[1 - s]);
                m.add("snapshot", DuelNet.GSON.fromJson(json[s], JsonObject.class));
                if (replay != null) { replay.mySeat = s; replay.opponent = g.names[1 - s]; m.add("replay", DuelNet.GSON.toJsonTree(replay)); }
                DuelNet.send(p, m);
            }
            if (replay != null) end(g);
        });
    }

    private void end(Game g) {
        g.over = true;
        games.remove(g.id);
        for (UUID u : g.players) playing.remove(u, g.id);
        g.thread.execute(() -> { if (g.duel != null) g.duel.close(); });
        g.thread.shutdown();
    }

    /** Leaving the server gives up the running duel. */
    public void left(ServerPlayer p) {
        invites.remove(p.getUUID());
        String id = playing.get(p.getUUID());
        Game g = id == null ? null : games.get(id);
        if (g != null && !g.over) { int seat = g.players[0].equals(p.getUUID()) ? 0 : 1; step(g, d -> d.forfeit(seat)); }
    }

    public void stopAll() {
        for (Game g : new ArrayList<>(games.values())) end(g);
        invites.clear();
        server = null;
    }

    public List<String> runningIds() { return new ArrayList<>(games.keySet()); }
}
