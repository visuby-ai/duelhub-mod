package com.duelhub.client;

import com.duelhub.engine.DuelSession;
import com.duelhub.engine.ReplayData;
import com.duelhub.engine.Resp;
import com.duelhub.engine.Session;
import com.duelhub.net.DuelNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Base64;

/** A duel against another player: the server runs it; this side shows its view and sends answers. */
public final class RemoteSession implements Session {
    public final String id;
    public final String opponent;
    private volatile DuelSession.Snapshot snapshot;
    private volatile ReplayData finished;
    private volatile long sentAt;
    /** Watching someone else's duel (no answers). */
    public volatile boolean watch;
    /** The other player asked for a rematch. */
    public volatile boolean rematchAsked;
    public volatile String banlist;
    /** Played at a table in the world (null: the flat duel screen), and your side of it. */
    public volatile com.duelhub.block.TableLayout table;
    public volatile int tableSide;
    private boolean rematchSent;

    RemoteSession(String id, String opponent) { this.id = id; this.opponent = opponent; }

    void update(JsonObject m) {
        snapshot = DuelNet.GSON.fromJson(m.get("snapshot"), DuelSession.Snapshot.class);
        if (m.has("replay")) finished = DuelNet.GSON.fromJson(m.get("replay"), ReplayData.class);
        watch = m.has("watch") && m.get("watch").getAsBoolean();
        rematchAsked = m.has("rematch") && m.get("rematch").getAsBoolean();
        banlist = m.has("banlist") ? m.get("banlist").getAsString() : null;
        if (m.has("table")) { JsonObject t = m.getAsJsonObject("table"); tableSide = t.get("side").getAsInt(); if (table == null || !table.master.equals(TableClient.pos(t))) table = TableClient.layout(t); }
        else table = null;
        sentAt = 0;
    }

    private volatile int answeredAt;
    @Override public int answeredAt() { return answeredAt; }

    private void send(String t, JsonObject m) {
        if (t.equals("answer") || t.equals("places") || t.equals("auto")) { var f = snapshot == null ? null : snapshot.feed(); answeredAt = f == null || f.isEmpty() ? 0 : f.get(f.size() - 1).n(); }
        m.addProperty("t", t);
        sentAt = System.currentTimeMillis();
        PacketDistributor.sendToServer(new DuelNet.ToServer(DuelNet.GSON.toJson(m)));
    }

    @Override public DuelSession.Snapshot snapshot() { return snapshot; }
    /** Waiting for the server's answer (at most a few seconds). */
    @Override public boolean busy() { return sentAt != 0 && System.currentTimeMillis() - sentAt < 5000; }
    @Override public ReplayData finished() { return finished; }

    @Override public void answer(Resp r) { if (busy()) return; JsonObject m = new JsonObject(); m.addProperty("bytes", Base64.getEncoder().encodeToString(r.bytes)); send("answer", m); }
    @Override public void answerPlaces(int type, int[][] zones) {
        if (busy()) return;
        JsonObject m = new JsonObject(); m.addProperty("type", type);
        JsonArray z = new JsonArray();
        for (int[] x : zones) { JsonArray a = new JsonArray(); for (int v : x) a.add(v); z.add(a); }
        m.add("zones", z); send("places", m);
    }
    @Override public void auto() { if (!busy()) send("auto", new JsonObject()); }
    @Override public void undo() { if (!busy()) send("undo", new JsonObject()); }
    @Override public void concede() { send("concede", new JsonObject()); }
    public void rematch() { if (!rematchSent) { rematchSent = true; send("rematch", new JsonObject()); sentAt = 0; } }
    public boolean rematchSent() { return rematchSent; }
    public void watchSide() { send("watchSide", new JsonObject()); sentAt = 0; }
    public void unwatch() { send("unwatch", new JsonObject()); sentAt = 0; }
    @Override public void close() {}
}
