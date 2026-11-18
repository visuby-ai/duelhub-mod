package com.duelhub.client;

import com.duelhub.block.DuelTableBlockEntity;
import com.duelhub.block.TableLayout;
import com.duelhub.engine.DuelSession;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

/**
 * Draws a duel on its table: the cards lying in their zones (face-down ones show their back), the piles,
 * both hands as card backs standing at the edges, and each player's name and LP above their side.
 */
public class TableRenderer implements BlockEntityRenderer<DuelTableBlockEntity> {
    public TableRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(DuelTableBlockEntity be, float pt, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        TableClient.View v = TableClient.view(be.getBlockPos());
        if (v == null || v.snap() == null || v.snap().players() == null) return;
        if (be.getLevel() != null) light = LevelRenderer.getLightColor(be.getLevel(), be.getBlockPos().above());
        Vec3 origin = Vec3.atLowerCornerOf(be.getBlockPos());
        Board b = new Board(v.layout(), v.viewSide(), origin, pose.last().pose(), buffers, light);
        DuelSession.Snapshot s = v.snap();
        b.zones();
        for (int seat = 0; seat < 2; seat++) {
            DuelSession.Side p = s.players()[seat];
            boolean me = seat == 0;
            int mRow = me ? 3 : 1, sRow = me ? 4 : 0;
            for (int z = 0; z < 5; z++) {
                int col = me ? 1 + z : 5 - z;
                b.card(p.monsters()[z], col, mRow, seat);
                b.card(p.spells()[z], col, sRow, seat);
            }
            b.card(p.spells()[5], me ? 0 : 6, mRow, seat);
            b.pile(p.grave(), me ? 6 : 0, mRow, seat);
            b.pile(p.banished(), me ? 7 : -1, mRow, seat);
            b.backs(p.extraCount(), me ? 0 : 6, sRow, seat);
            b.backs(p.deckCount(), me ? 6 : 0, sRow, seat);
            if (!(v.seated() && me)) b.hand(p.hand().size(), seat); // your own hand is on your screen
        }
        DuelSession.CardView l = s.players()[0].monsters()[5] != null ? s.players()[0].monsters()[5] : s.players()[1].monsters()[6];
        DuelSession.CardView r = s.players()[0].monsters()[6] != null ? s.players()[0].monsters()[6] : s.players()[1].monsters()[5];
        if (l != null) b.card(l, 2, 2, l.seat());
        if (r != null) b.card(r, 4, 2, r.seat());
        // names and LP floating over each side, the turn in the middle
        for (int seat = 0; seat < 2; seat++) {
            if (v.seated() && seat == 0) continue; // your own LP is on your screen; a label here would float in your face
            DuelSession.Side p = s.players()[seat];
            String t = p.name() + "  LP " + p.lp();
            b.label(t, 0, seat == 0 ? -1.15 : 1.15, 0.75, s.turnPlayer() == seat ? 0xFFE6BD69 : 0xFFE8EEF7, pose);
        }
        if (s.winner() >= 0) b.label(s.winner() == 2 ? "DRAW" : s.players()[s.winner() == 0 ? 0 : 1].name() + " WINS", 0, 0, 0.45, 0xFF7DFFA3, pose);
        else if (!s.chain().isEmpty()) b.label("Chain " + s.chain().size(), 0, 0, 0.3, 0xFFFF6B6B, pose);
    }

    @Override public boolean shouldRenderOffScreen(DuelTableBlockEntity be) { return true; }
    @Override public int getViewDistance() { return 48; }
    @Override public AABB getRenderBoundingBox(DuelTableBlockEntity be) { return new AABB(be.getBlockPos()).inflate(3, 2, 3); }

    /** Drawing helpers for one table this frame. */
    private static final class Board {
        final TableLayout t; final int side; final Vec3 origin; final Matrix4f m; final MultiBufferSource buffers; final int light;
        final CardImages images = ClientData.images();
        Board(TableLayout t, int side, Vec3 origin, Matrix4f m, MultiBufferSource buffers, int light) { this.t = t; this.side = side; this.origin = origin; this.m = m; this.buffers = buffers; this.light = light; }

        ResourceLocation tex(DuelSession.CardView c) {
            if (c.hidden() || c.faceDown()) return CardImages.BACK;
            ResourceLocation r = images.get(c.code(), CardImages.Size.SMALL);
            return r != null ? r : CardImages.BACK;
        }

        /** A card lying flat; its top points away from its owner, defence position turns it sideways. */
        void flat(ResourceLocation tex, double cu, double cv, double up, int owner, boolean sideways) {
            double ax = 1, ay = 0, bx = 0, by = 1; // image right and image up, in (u, v)
            if (owner == 1) { ax = -1; by = -1; }
            if (sideways) { double nax = -ay, nay = ax, nbx = -by, nby = bx; ax = nax; ay = nay; bx = nbx; by = nby; } // a quarter turn
            double hw = TableLayout.CARD_W / 2, hh = TableLayout.CARD_H / 2;
            VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(tex));
            vertex(vc, cu - ax * hw - bx * hh, cv - ay * hw - by * hh, up, 0, 1);
            vertex(vc, cu + ax * hw - bx * hh, cv + ay * hw - by * hh, up, 1, 1);
            vertex(vc, cu + ax * hw + bx * hh, cv + ay * hw + by * hh, up, 1, 0);
            vertex(vc, cu - ax * hw + bx * hh, cv - ay * hw + by * hh, up, 0, 0);
        }

        void vertex(VertexConsumer vc, double u, double v, double up, float s, float tt) {
            Vec3 w = t.at(side, u, v, up).subtract(origin);
            vc.addVertex(m, (float) w.x, (float) w.y, (float) w.z).setColor(255, 255, 255, 255).setUv(s, tt)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(0, 1, 0);
        }

        private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");

        /** Faint dark spaces on the felt for every zone, so the empty board reads as a duel field. */
        void zones() {
            VertexConsumer vc = buffers.getBuffer(RenderType.entityTranslucent(WHITE));
            for (int row = 0; row < 5; row++) {
                if (row == 2) { zone(vc, 2, 2); zone(vc, 4, 2); continue; }
                boolean near = row >= 3;
                for (int col = 0; col <= 6; col++) zone(vc, col, row);
                if (row == 1 || row == 3) zone(vc, near ? 7 : -1, row); // banished
            }
        }
        private void zone(VertexConsumer vc, int col, int row) {
            double cu = TableLayout.u(col), cv = TableLayout.v(row), hw = TableLayout.CELL_W / 2 - 0.02, hh = TableLayout.CELL_H / 2 - 0.02;
            shade(vc, cu - hw, cv - hh); shade(vc, cu + hw, cv - hh); shade(vc, cu + hw, cv + hh); shade(vc, cu - hw, cv + hh);
        }
        private void shade(VertexConsumer vc, double u, double v) {
            Vec3 w = t.at(side, u, v, 0.001).subtract(origin);
            vc.addVertex(m, (float) w.x, (float) w.y, (float) w.z).setColor(10, 30, 20, 70).setUv(0, 0)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(0, 1, 0);
        }

        void card(DuelSession.CardView c, int col, int row, int owner) {
            if (c == null) return;
            flat(tex(c), TableLayout.u(col), TableLayout.v(row), 0.002, owner, c.location() == com.duelhub.engine.Ocg.MZONE && c.defense());
        }

        void pile(List<DuelSession.CardView> cards, int col, int row, int owner) {
            if (cards.isEmpty()) return;
            flat(tex(cards.get(cards.size() - 1)), TableLayout.u(col), TableLayout.v(row), 0.002 + Math.min(cards.size(), 40) * 0.0015, owner, false);
        }

        void backs(int count, int col, int row, int owner) {
            if (count <= 0) return;
            flat(CardImages.BACK, TableLayout.u(col), TableLayout.v(row), 0.002 + Math.min(count, 40) * 0.0015, owner, false);
        }

        /** A hand: card backs standing just off the table edge, in front of their owner. */
        void hand(int n, int owner) {
            if (n <= 0) return;
            double edge = owner == 0 ? -1.06 : 1.06, step = Math.min(TableLayout.CARD_W + 0.02, 1.8 / n);
            double w = TableLayout.CARD_W / 2, h = TableLayout.CARD_H;
            VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(CardImages.BACK));
            for (int i = 0; i < n; i++) {
                double cu = (i - (n - 1) / 2.0) * step;
                vertex(vc, cu - w, edge, 0.06, 0, 1);
                vertex(vc, cu + w, edge, 0.06, 1, 1);
                vertex(vc, cu + w, edge, 0.06 + h, 1, 0);
                vertex(vc, cu - w, edge, 0.06 + h, 0, 0);
            }
        }

        /** Text that always faces the camera. */
        void label(String text, double u, double v, double up, int color, PoseStack pose) {
            Font font = Minecraft.getInstance().font;
            Vec3 w = t.at(side, u, v, up).subtract(origin);
            pose.pushPose();
            pose.translate(w.x, w.y, w.z);
            pose.mulPose(Minecraft.getInstance().getEntityRenderDispatcher().cameraOrientation());
            pose.scale(0.016f, -0.016f, 0.016f);
            float x = -font.width(text) / 2f;
            font.drawInBatch(text, x, 0, color, false, pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0x80000000, light);
            pose.popPose();
        }
    }
}
