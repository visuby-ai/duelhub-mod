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

    public static void install() { DuelNet.clientHandler = ClientNet::handle; }

    private static void handle(JsonObject m) {
        Minecraft mc = Minecraft.getInstance();
        switch (m.get("t").getAsString()) {
            case "invite" -> mc.setScreen(new InviteScreen(UUID.fromString(m.get("from").getAsString()), m.get("fromName").getAsString()));
            case "notice" -> {
                JsonArray a = m.getAsJsonArray("args");
                Object[] args = new Object[a == null ? 0 : a.size()];
                for (int i = 0; i < args.length; i++) args[i] = a.get(i).getAsString();
                if (mc.player != null) mc.player.displayClientMessage(Component.translatable(m.get("key").getAsString(), args), false);
            }
            case "state" -> {
                String id = m.get("id").getAsString();
                if (current == null || !current.id.equals(id)) current = new RemoteSession(id, m.get("opponent").getAsString());
                current.update(m);
                if (!(mc.screen instanceof DuelScreen ds && ds.session() == current)) mc.setScreen(new DuelScreen(current));
            }
            default -> {}
        }
    }

    public static void challenge(UUID target, int[] main, int[] extra) {
        JsonObject m = new JsonObject(); m.addProperty("t", "challenge"); m.addProperty("target", target.toString());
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
