package com.duelhub.client;

import com.duelhub.DuelHub;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.level.GameType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.lwjgl.glfw.GLFW;

/** Set-up of the test clients started by Gradle. src/dev is not part of the mod file. */
@EventBusSubscriber(modid = DuelHub.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class DevSetup {
    private DevSetup() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent e) {
        DevDriver.install();
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent ev) -> {
            if (!(ev.getServer() instanceof IntegratedServer s)) return;
            s.setUsesAuthentication(false); // test clients have no real login, so a test world must not check sessions
            // -Dduelhub.lan=port opens the test world to LAN (creative, commands on) as soon as it starts
            String port = System.getProperty("duelhub.lan", "");
            if (port.matches("\\d+")) Minecraft.getInstance().execute(() -> s.publishServer(GameType.CREATIVE, true, Integer.parseInt(port)));
        });
        // -Dduelhub.window=x,y,w,h places the game window (for testing two players side by side)
        String w = System.getProperty("duelhub.window", "");
        if (!w.matches("\\d+,\\d+,\\d+,\\d+")) return;
        String[] p = w.split(",");
        e.enqueueWork(() -> Minecraft.getInstance().execute(() -> {
            long h = Minecraft.getInstance().getWindow().getWindow();
            GLFW.glfwSetWindowSize(h, Integer.parseInt(p[2]), Integer.parseInt(p[3]));
            GLFW.glfwSetWindowPos(h, Integer.parseInt(p[0]), Integer.parseInt(p[1]));
        }));
    }
}
