package com.duelhub.client;

import com.duelhub.DuelHub;
import com.duelhub.block.TableLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.Input;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * Your place in a running duel against another player. Esc only puts the duel screen away: you can look around
 * (at a table you stay in your seat), a hint says how to come back, and the screen returns by itself when it is
 * your move. The server also keeps players in their seats (ServerDuels.holdSeats).
 */
@EventBusSubscriber(modid = DuelHub.MODID, value = Dist.CLIENT)
public final class DuelSeat {
    private DuelSeat() {}

    /** The screen should come back as soon as nothing else (chat, inventory, pause menu) is open. */
    private static boolean wantOpen;

    /** Your own duel that is still being played, or null. */
    static RemoteSession running() {
        RemoteSession rs = ClientNet.current();
        return rs != null && !rs.watch && rs.snapshot() != null && rs.snapshot().players() != null && rs.snapshot().winner() < 0 ? rs : null;
    }

    /** A new state arrived for the current duel. */
    static void stateArrived(RemoteSession rs, boolean newDuel) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof DuelScreen ds && ds.session() == rs) { wantOpen = false; return; }
        if (newDuel || rs.watch) { open(); return; }
        var s = rs.snapshot();
        if (ChainMode.passes(rs, s)) { wantOpen = false; rs.answer(com.duelhub.engine.Resp.chain(-1)); return; } // not worth asking
        wantOpen = s != null && (s.winner() >= 0 || s.myPrompt());
    }

    /** Back to the duel, looking at the table when it is played at one. */
    static void open() {
        Minecraft mc = Minecraft.getInstance();
        RemoteSession rs = ClientNet.current();
        wantOpen = false;
        if (rs == null) return;
        TableLayout t = rs.watch ? null : rs.table;
        if (t != null && mc.player != null) {
            float yaw = t.seatYaw(rs.tableSide);
            mc.player.setYRot(yaw); mc.player.yRotO = yaw; mc.player.setYHeadRot(yaw);
            mc.player.setXRot(TableLayout.SEAT_PITCH); mc.player.xRotO = TableLayout.SEAT_PITCH;
        }
        mc.setScreen(new DuelScreen(rs));
    }

    private static boolean away() { return Minecraft.getInstance().screen == null && running() != null; }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post e) {
        if (!wantOpen) return;
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        // a window without focus opens the pause menu by itself: that one may be replaced
        if (s == null || s instanceof HubScreen || s instanceof PauseScreen && !mc.isWindowActive()) open();
    }

    /** Seated players can turn their head, not walk away. */
    @SubscribeEvent
    public static void move(MovementInputUpdateEvent e) {
        RemoteSession rs = running();
        if (rs == null || rs.table == null || e.getEntity() != Minecraft.getInstance().player) return;
        Input in = e.getInput();
        in.leftImpulse = in.forwardImpulse = 0;
        in.up = in.down = in.left = in.right = in.jumping = in.shiftKeyDown = false;
    }

    /** Right-click: back to the duel. At a table, left clicks do nothing (they would break it). */
    @SubscribeEvent
    public static void click(InputEvent.InteractionKeyMappingTriggered e) {
        if (!away()) return;
        if (e.isUseItem()) {
            e.setCanceled(true); e.setSwingHand(false);
            Minecraft.getInstance().tell(() -> { if (away()) open(); });
        } else if (e.isAttack() && running().table != null) { e.setCanceled(true); e.setSwingHand(false); }
    }

    @SubscribeEvent
    public static void hint(RenderGuiEvent.Post e) {
        if (!away()) return;
        var g = e.getGuiGraphics();
        Font font = Minecraft.getInstance().font;
        Component text = Tr.t("duelhub.duel.back");
        int w = font.width(text), x = g.guiWidth() / 2, y = g.guiHeight() / 2 + 24;
        g.fill(x - w / 2 - 6, y - 5, x + w / 2 + 6, y + 13, 0xC0141E30);
        g.drawCenteredString(font, text, x, y, 0xFFE6BD69);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut e) { wantOpen = false; ClientNet.reset(); }
}
