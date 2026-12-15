package com.duelhub.client;

import com.duelhub.net.DuelNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.UUID;

/** The client side of duels between players: invites, notices and the duel's state. */
public final class ClientNet {
    private ClientNet() {}

    private static RemoteSession current;
    /** Duels running on this server (for watching), newest answer from the server. */
    public static volatile List<JsonObject> duels = List.of();
    private static long listAskedAt;
    /** Rooms waiting for a player, and your own room (null: none). */
    public static volatile List<JsonObject> rooms = List.of();
    public static volatile JsonObject myRoom;
    /** The server answered at least once (it has the mod). */
    public static volatile boolean listed;
    private static Object lastConnection;

    public static void install() { DuelNet.clientHandler = ClientNet::handle; }

    private static void handle(JsonObject m) {
        Minecraft mc = Minecraft.getInstance();
        switch (m.get("t").getAsString()) {
            case "invite" -> mc.setScreen(new InviteScreen(UUID.fromString(m.get("from").getAsString()), m.get("fromName").getAsString()).banlist(m.has("banlist") ? m.get("banlist").getAsString() : null));
            case "notice" -> {
                JsonArray a = m.getAsJsonArray("args");
                Object[] args = new Object[a == null ? 0 : a.size()];
                for (int i = 0; i < args.length; i++) args[i] = a.get(i).getAsString();
                if (mc.player != null) mc.player.displayClientMessage(Component.translatable(m.get("key").getAsString(), args), false);
            }
            case "list" -> {
                List<JsonObject> l = new java.util.ArrayList<>();
                for (var e : m.getAsJsonArray("duels")) l.add(e.getAsJsonObject());
                duels = l;
                List<JsonObject> r = new java.util.ArrayList<>();
                if (m.has("rooms")) for (var e : m.getAsJsonArray("rooms")) r.add(e.getAsJsonObject());
                rooms = r;
                myRoom = m.has("myRoom") ? m.getAsJsonObject("myRoom") : null;
                listed = true;
            }
            case "state" -> {
                String id = m.get("id").getAsString();
                boolean fresh = current == null || !current.id.equals(id);
                if (fresh) current = new RemoteSession(id, m.get("opponent").getAsString());
                current.update(m);
                DuelSeat.stateArrived(current, fresh);
            }
            case "table" -> TableClient.put(m);
            case "tableClear" -> TableClient.clear(m);
            case "tableOpen" -> mc.setScreen(new TableScreen(m));
            default -> {}
        }
    }

    /** Your duel with another player (or the one you watch), if any. */
    public static RemoteSession current() { return current; }

    private static void send(JsonObject m) { PacketDistributor.sendToServer(new DuelNet.ToServer(DuelNet.GSON.toJson(m))); }

    /** Forgets everything about the server (left it, or joined another). */
    static void reset() { TableClient.clearAll(); current = null; rooms = List.of(); duels = List.of(); myRoom = null; listed = false; listAskedAt = 0; }

    /** Asks the server for its running duels (at most every 3 seconds). */
    public static void askList() { askList(3000); }
    public static void askList(long every) {
        var conn = Minecraft.getInstance().getConnection();
        if (conn != lastConnection) { reset(); lastConnection = conn; } // another world / server
        if (conn == null || System.currentTimeMillis() - listAskedAt < every) return;
        listAskedAt = System.currentTimeMillis();
        JsonObject m = new JsonObject(); m.addProperty("t", "list"); send(m);
    }

    public static void createRoom(int[] main, int[] extra, String banlist, boolean priv) { createRoom(main, extra, banlist, priv, null); }
    /** table: the table's first block (sit down there), or null. */
    public static void createRoom(int[] main, int[] extra, String banlist, boolean priv, net.minecraft.core.BlockPos table) {
        JsonObject m = new JsonObject(); m.addProperty("t", "roomCreate"); m.addProperty("private", priv);
        if (table != null) { JsonArray a = new JsonArray(); a.add(table.getX()); a.add(table.getY()); a.add(table.getZ()); m.add("table", a); }
        if (banlist != null) m.addProperty("banlist", banlist);
        m.add("main", DuelNet.GSON.toJsonTree(main)); m.add("extra", DuelNet.GSON.toJsonTree(extra));
        send(m);
    }
    public static void closeRoom() { JsonObject m = new JsonObject(); m.addProperty("t", "roomClose"); send(m); myRoom = null; }
    /** Joins a listed room (id) or a private one (code). */
    public static void joinRoom(String id, String code, int[] main, int[] extra) {
        JsonObject m = new JsonObject(); m.addProperty("t", "roomJoin");
        if (code != null) m.addProperty("code", code); else m.addProperty("id", id);
        m.add("main", DuelNet.GSON.toJsonTree(main)); m.add("extra", DuelNet.GSON.toJsonTree(extra));
        send(m);
    }

    public static void watch(String id) { JsonObject m = new JsonObject(); m.addProperty("t", "watch"); m.addProperty("id", id.contains("#") ? id.substring(0, id.indexOf('#')) : id); send(m); }

    public static void challenge(UUID target, int[] main, int[] extra, String banlist) {
        JsonObject m = new JsonObject(); m.addProperty("t", "challenge"); m.addProperty("target", target.toString());
        if (banlist != null) m.addProperty("banlist", banlist);
        m.add("main", DuelNet.GSON.toJsonTree(main)); m.add("extra", DuelNet.GSON.toJsonTree(extra));
        PacketDistributor.sendToServer(new DuelNet.ToServer(DuelNet.GSON.toJson(m)));
    }

    public static void reply(boolean accept, int[] main, int[] extra) {
        JsonObject m = new JsonObject(); m.addProperty("t", "reply"); m.addProperty("accept", accept);
        m.add("main", DuelNet.GSON.toJsonTree(main == null ? new int[0] : main)); m.add("extra", DuelNet.GSON.toJsonTree(extra == null ? new int[0] : extra));
        PacketDistributor.sendToServer(new DuelNet.ToServer(DuelNet.GSON.toJson(m)));
    }

    /** Other players on this server (for the challenge list). */
    public static List<net.minecraft.client.multiplayer.PlayerInfo> others() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.player == null) return List.of();
        return mc.getConnection().getOnlinePlayers().stream().filter(p -> !p.getProfile().getId().equals(mc.player.getUUID())).toList();
    }
}
