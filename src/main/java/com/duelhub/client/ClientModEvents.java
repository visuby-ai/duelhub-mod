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

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerBlockEntityRenderer(ModContent.DUEL_TABLE_BE.get(), TableRenderer::new);
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent ev) -> {
            if (ev.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) ClientData.images().tick(); // card pictures for tables, with no screen open
            if (ev.getStage() == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) TableProjector.capture(ev);
        });
    }
}
