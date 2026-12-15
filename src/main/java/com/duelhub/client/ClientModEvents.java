package com.duelhub.client;

import com.duelhub.DuelHub;
import com.duelhub.ModContent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client setup on the mod bus: the duel table's renderer, and a per-frame hook for tables in the world. */
@EventBusSubscriber(modid = DuelHub.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class ClientModEvents {
    private ClientModEvents() {}

    /** Development only: -Dduelhub.window=x,y,w,h places the game window (for testing two players side by side). */
    @SubscribeEvent
    public static void setup(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent e) {
        String w = System.getProperty("duelhub.window", "");
        if (!w.matches("\\d+,\\d+,\\d+,\\d+")) return;
        String[] p = w.split(",");
        e.enqueueWork(() -> net.minecraft.client.Minecraft.getInstance().execute(() -> {
            long h = net.minecraft.client.Minecraft.getInstance().getWindow().getWindow();
            org.lwjgl.glfw.GLFW.glfwSetWindowSize(h, Integer.parseInt(p[2]), Integer.parseInt(p[3]));
            org.lwjgl.glfw.GLFW.glfwSetWindowPos(h, Integer.parseInt(p[0]), Integer.parseInt(p[1]));
        }));
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        DevDriver.install();
        e.registerBlockEntityRenderer(ModContent.DUEL_TABLE_BE.get(), TableRenderer::new);
        // development only: -Dduelhub.lan=port opens the test world to LAN (creative, commands on) as soon as it starts
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStartedEvent ev) -> {
            String port = System.getProperty("duelhub.lan", "");
            if (port.matches("\\d+") && ev.getServer() instanceof net.minecraft.client.server.IntegratedServer s)
                net.minecraft.client.Minecraft.getInstance().execute(() -> s.publishServer(net.minecraft.world.level.GameType.CREATIVE, true, Integer.parseInt(port)));
        });
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent ev) -> {
            if (ev.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) ClientData.images().tick(); // card pictures for tables, with no screen open
            if (ev.getStage() == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) TableProjector.capture(ev);
        });
    }
}
