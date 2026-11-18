package com.duelhub.net;

import com.duelhub.DuelHub;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Duels between players: one message type each way, carrying JSON.
 * To the server: challenge, reply, answer, places, auto, undo, concede.
 * To players: invite, declined, state (the table from that player's side), ended (with the replay), notice.
 */
public final class DuelNet {
    private DuelNet() {}

    public static final Gson GSON = new Gson();
    private static final int MAX = 1 << 20;
    private static final StreamCodec<ByteBuf, String> TEXT = ByteBufCodecs.stringUtf8(MAX);

    public record ToServer(String json) implements CustomPacketPayload {
        public static final Type<ToServer> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(DuelHub.MODID, "to_server"));
        public static final StreamCodec<ByteBuf, ToServer> CODEC = TEXT.map(ToServer::new, ToServer::json);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ToClient(String json) implements CustomPacketPayload {
        public static final Type<ToClient> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(DuelHub.MODID, "to_client"));
        public static final StreamCodec<ByteBuf, ToClient> CODEC = TEXT.map(ToClient::new, ToClient::json);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Client-side handler, set by the client setup (dedicated servers never set it). */
    public static java.util.function.Consumer<JsonObject> clientHandler = m -> {};

    public static void register(RegisterPayloadHandlersEvent e) {
        PayloadRegistrar r = e.registrar("1").optional(); // players without the mod can still join
        r.playToServer(ToServer.TYPE, ToServer.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) {
                try { com.duelhub.server.ServerDuels.get().handle(sp, GSON.fromJson(p.json(), JsonObject.class)); }
                catch (RuntimeException ex) { DuelHub.LOG.warn("Duel Hub: bad message from {}: {}", sp.getGameProfile().getName(), ex.toString()); }
            }
        }));
        r.playToClient(ToClient.TYPE, ToClient.CODEC, (p, ctx) -> ctx.enqueueWork(() -> clientHandler.accept(GSON.fromJson(p.json(), JsonObject.class))));
    }

    public static void send(ServerPlayer to, JsonObject m) {
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(to, new ToClient(GSON.toJson(m)));
    }
}
