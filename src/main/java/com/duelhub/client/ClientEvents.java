package com.duelhub.client;

import com.duelhub.DuelHub;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/** /duelhub opens the duel menu (no table needed). */
@EventBusSubscriber(modid = DuelHub.MODID, value = Dist.CLIENT)
public final class ClientEvents {
    private ClientEvents() {}

    static { ClientNet.install(); } // duels between players: messages from the server

    /** A "Duel Hub" button on the title screen: duel, build decks and open packs without loading a world. */
    @SubscribeEvent
    public static void titleButton(net.neoforged.neoforge.client.event.ScreenEvent.Init.Post e) {
        if (e.getScreen() instanceof net.minecraft.client.gui.screens.TitleScreen) {
            e.addListener(net.minecraft.client.gui.components.Button.builder(net.minecraft.network.chat.Component.literal("Duel Hub"),
                    b -> Minecraft.getInstance().setScreen(new DuelMenuScreen())).bounds(4, 4, 70, 20).build());
        }
    }

    @SubscribeEvent
    public static void commands(RegisterClientCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("duelhub").executes(ctx -> {
            Minecraft mc = Minecraft.getInstance();
            mc.tell(() -> mc.setScreen(new DuelMenuScreen())); // after the chat screen closes
            return 1;
        }).then(Commands.literal("table").executes(ctx -> { // the nearest duel table, as if right-clicked
            if (DuelSeat.running() != null) { Minecraft.getInstance().tell(DuelSeat::open); return 1; } // back to the duel you are in
            com.google.gson.JsonObject m = new com.google.gson.JsonObject(); m.addProperty("t", "tableNear");
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(new com.duelhub.net.DuelNet.ToServer(com.duelhub.net.DuelNet.GSON.toJson(m)));
            return 1;
        })).then(Commands.literal("online").executes(ctx -> { // straight to the rooms
            Minecraft mc = Minecraft.getInstance();
            mc.tell(() -> mc.setScreen(new OnlineScreen()));
            return 1;
        })));
    }
}
