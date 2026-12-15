package com.duelhub;

import com.duelhub.net.DuelNet;
import com.duelhub.server.ServerDuels;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

@Mod(DuelHub.MODID)
public final class DuelHub {
    public static final String MODID = "duelhub";
    public static final Logger LOG = LogUtils.getLogger();

    public DuelHub(IEventBus modBus) {
        ModContent.register(modBus);
        modBus.addListener(DuelNet::register);
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> {
            ServerDuels.get().attach(e.getServer());
            // development only: test clients have no real login, so a test world must not check sessions
            if (!net.neoforged.fml.loading.FMLEnvironment.production && !e.getServer().isDedicatedServer()) e.getServer().setUsesAuthentication(false);
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> ServerDuels.get().stopAll());
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.tick.ServerTickEvent.Post e) -> { if (e.getServer().getTickCount() % 200 == 0) ServerDuels.get().tick(); if (e.getServer().getTickCount() % 20 == 0) ServerDuels.get().tableTick(); if (e.getServer().getTickCount() % 5 == 0) ServerDuels.get().holdSeats(); });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p && !e.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY) && ServerDuels.get().seated(p)) e.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> { if (e.getEntity() instanceof ServerPlayer p) ServerDuels.get().left(p); });
    }
}
