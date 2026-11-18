package com.duelhub.client;

import com.duelhub.data.CardDb;
import com.duelhub.data.Gacha;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Free gacha like the website: real card sets as packs, foil and rainbow finishes, a collection. */
public class GachaScreen extends HubScreen {
    private static final int[] TIER_COLOR = {0xFF9FB3C8, 0xFF7FD6FF, 0xFFFFD56B, 0xFFE9A8FF};
    private static boolean showCollection;
    private static int collectionFilter; // 0 all, 1 foil, 2 rainbow
    private static String query = "";

    private EditBox search;
    private Gacha.Pack selected;
    private int scroll, rows, detailScroll, detailRows;

    // opening
    private List<Gacha.Pull> pulls;
    private boolean[] open;
    private long[] flippedAt;
    private boolean torn;
    private long tornAt, spotAt;
    private Gacha.Pull spot;
    private Set<String> framesBefore;
    private List<String> framesGained = List.of();

    public GachaScreen() { super(Tab.GACHA); }

    private Gacha gacha() { return ClientData.gacha(); }

    @Override
    protected void init() {
        search = addRenderableWidget(new EditBox(font, 8, TOP + 3, Math.min(160, width / 3), 16, Component.translatable("duelhub.gacha.search")));
        search.setHint(Component.translatable("duelhub.gacha.search"));
        search.setValue(query);
        search.setResponder(s -> { query = s; scroll = 0; });
        search.visible = pulls == null;
    }

    private void sound(SoundEvent e, float pitch) { minecraft.getSoundManager().play(SimpleSoundInstance.forUI(e, pitch)); }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        Gacha gc = gacha();
        if (gc == null) { g.drawCenteredString(font, Component.translatable("duelhub.gacha.needCards"), width / 2, height / 2, MUTED); return; }
        if (pulls != null) return; // the opening is drawn on top (afterRender)
        switch (gc.state()) {
            case MISSING, FAILED -> {
                int y = height / 2 - 30;
                for (var l : font.split(gc.state() == Gacha.State.FAILED ? Component.translatable("duelhub.menu.failed", gc.error()) : Component.translatable("duelhub.gacha.needPacks"), Math.min(360, width - 40)))
                    { g.drawCenteredString(font, l, width / 2, y, 0xFFCFDCEC); y += 11; }
                button(g, width / 2 - 100, y + 8, 200, 20, Component.translatable("duelhub.gacha.download").getString(), () -> gc.buildAsync(db()));
            }
            case BUILDING -> {
                g.drawCenteredString(font, Component.translatable("duelhub.gacha.building"), width / 2, height / 2 - 10, TEXT);
                int x = (int) (System.currentTimeMillis() / 6 % 180);
                g.fill(width / 2 - 100, height / 2 + 4, width / 2 + 100, height / 2 + 10, 0xFF1B2433);
                g.fill(width / 2 - 100 + x, height / 2 + 4, width / 2 - 80 + x, height / 2 + 10, GOLD);
            }
            case READY -> { if (showCollection) collection(g); else packs(g); }
        }
    }

    // ---------------------------------------------------------------- packs

    private void packs(GuiGraphics g) {
        Gacha gc = gacha();
        int sx = 8 + Math.min(160, width / 3) + 6;
        button(g, sx, TOP + 3, 90, 16, Component.translatable("duelhub.gacha.collection").getString(), () -> { showCollection = true; scroll = 0; search.visible = false; });
        g.drawString(font, clip(Component.translatable("duelhub.gacha.summary", gc.collection().opened, gc.collection().cards.size()).getString(), width - sx - 104), sx + 96, TOP + 7, MUTED, false);
        String q = query.trim().toLowerCase();
        List<Gacha.Pack> list = new ArrayList<>();
        for (Gacha.Pack p : gc.packs()) if (q.isEmpty() || p.name.toLowerCase().contains(q) || p.id.toLowerCase().contains(q)) list.add(p);
        int dw = selected == null ? 0 : Math.max(150, width / 3);
        int x0 = 8, y0 = TOP + 24, w = width - 16 - dw - (dw > 0 ? 6 : 0), h = height - y0 - 4;
        int tw = 52, th = tw * 86 / 59 + 22, per = Math.max(1, (w + 4) / (tw + 4));
        rows = (list.size() + per - 1) / per;
        g.enableScissor(x0, y0, x0 + w, y0 + h);
        for (int r = scroll; r < Math.min(rows, scroll + h / th + 1); r++) for (int k = 0; k < per; k++) {
            int i = r * per + k;
            if (i >= list.size()) break;
            Gacha.Pack p = list.get(i);
            int x = x0 + k * (tw + 4), y = y0 + (r - scroll) * th;
            card(g, p.cover, x, y, tw, tw * 86 / 59);
            if (p.original) { g.fill(x, y, x + tw, y + 9, 0xE0E6BD69); g.drawCenteredString(font, "ORIGINAL", x + tw / 2, y + 1, 0xFF1B1209); }
            if (p == selected) outline(g, x, y, tw, tw * 86 / 59, GOLD);
            g.drawString(font, clip(p.name, tw), x, y + tw * 86 / 59 + 2, TEXT, false);
            int own = gc.owned(p);
            g.fill(x, y + tw * 86 / 59 + 13, x + tw, y + tw * 86 / 59 + 16, 0xFF1B2433);
            g.fill(x, y + tw * 86 / 59 + 13, x + tw * own / Math.max(1, p.size()), y + tw * 86 / 59 + 16, GOLD);
            hits.add(new Hit(x, Math.max(y, y0), tw, th - 4, () -> { selected = p; detailScroll = 0; }, null, 0));
        }
        g.disableScissor();
        if (selected != null) detail(g, width - dw - 6, TOP + 24, dw, height - TOP - 28);
    }

    private void detail(GuiGraphics g, int x, int y, int w, int h) {
        Gacha.Pack p = selected;
        Gacha gc = gacha();
        g.fill(x, y, x + w, y + h, PANEL);
        g.drawString(font, clip(p.name, w - 8), x + 4, y + 4, GOLD, false);
        int[] count = new int[4];
        for (int t : p.tiers) count[t]++;
        g.drawString(font, clip(p.id + " · " + p.size() + " · UR " + count[3] + " · SR " + count[2] + " · R " + count[1] + " · N " + count[0], w - 8), x + 4, y + 15, MUTED, false);
        g.drawString(font, Component.translatable("duelhub.gacha.owned", gc.owned(p), p.size()), x + 4, y + 26, TEXT, false);
        button(g, x + 4, y + 38, w - 8, 18, Component.translatable("duelhub.gacha.open").getString(), () -> startOpening(p));
        List<Integer> codes = new ArrayList<>();
        for (int c : p.codes) codes.add(c);
        int[] mark = new int[codes.size()];
        for (int i = 0; i < mark.length; i++) { int[] o = gc.collection().cards.get(codes.get(i)); mark[i] = o == null ? 0xFF333B48 : TIER_COLOR[p.tiers[i]]; }
        detailRows = grid(g, codes, x + 4, y + 62, w - 8, h - 66, 24, detailScroll, null, null, mark);
    }

    // ---------------------------------------------------------------- collection

    private void collection(GuiGraphics g) {
        Gacha gc = gacha();
        button(g, 8, TOP + 3, 90, 16, Component.translatable("duelhub.gacha.packs").getString(), () -> { showCollection = false; scroll = 0; search.visible = true; });
        String[] f = {"duelhub.gacha.all", "duelhub.gacha.foil", "duelhub.gacha.rainbow"};
        button(g, 102, TOP + 3, 80, 16, Component.translatable(f[collectionFilter]).getString(), () -> { collectionFilter = (collectionFilter + 1) % 3; scroll = 0; });
        List<Integer> codes = new ArrayList<>();
        int foil = 0, rainbow = 0;
        for (var e : gc.collection().cards.entrySet()) {
            int[] c = e.getValue();
            if (c[1] > 0) foil++; if (c[2] > 0) rainbow++;
            if (collectionFilter == 0 || c[collectionFilter] > 0) codes.add(e.getKey());
        }
        codes.sort(java.util.Comparator.comparing(c -> db().name(c)));
        g.drawString(font, Component.translatable("duelhub.gacha.colInfo", gc.collection().cards.size(), foil, rainbow), 188, TOP + 7, MUTED, false);
        int[] mark = new int[codes.size()];
        for (int i = 0; i < mark.length; i++) { int[] c = gc.collection().cards.get(codes.get(i)); mark[i] = c[2] > 0 ? rainbowColor(i) : c[1] > 0 ? 0xFFCFE6FF : 0; }
        int pw = Math.max(110, width / 4);
        rows = grid(g, codes, 8, TOP + 24, width - pw - 22, height - TOP - 28, 32, scroll, null, null, mark);
        preview(g, width - pw - 6, TOP + 4, pw, height - TOP - 10);
    }

    private static int rainbowColor(int offset) {
        float h = ((System.currentTimeMillis() / 12 + offset * 40) % 360) / 360f;
        return 0xFF000000 | java.awt.Color.HSBtoRGB(h, 0.6f, 1f) & 0xFFFFFF;
    }

    // ---------------------------------------------------------------- opening

    private void startOpening(Gacha.Pack p) {
        framesBefore = ProfileScreen.unlockedFrames();
        pulls = gacha().open(p);
        open = new boolean[pulls.size()];
        flippedAt = new long[pulls.size()];
        torn = false; spot = null;
        search.visible = false;
        sound(SoundEvents.BOOK_PAGE_TURN, 0.8f);
    }

    private int bestTier() { int b = 0; for (Gacha.Pull x : pulls) b = Math.max(b, x.tier() + (x.finish().equals("rainbow") ? 1 : 0)); return Math.min(3, b); }

    @Override
    protected void afterRender(GuiGraphics g, int mx, int my) {
        if (pulls == null) return;
        hits.clear();
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        g.fill(0, 0, width, height, 0xF2050A14);
        long now = System.currentTimeMillis();
        int best = bestTier();
        if (!torn) {
            // the pack: glows in the colour of its best card, shakes a little
            int w = Math.min(120, height / 2), h = w * 86 / 59, x = width / 2 - w / 2, y = height / 2 - h / 2 - 10;
            float shake = best >= 2 ? (float) Math.sin(now / 40.0) * 1.5f : 0;
            g.pose().pushPose(); g.pose().translate(shake, 0, 0);
            glow(g, x, y, w, h, best == 3 ? rainbowColor(0) : TIER_COLOR[best], 6);
            card(g, selected.cover, x, y, w, h);
            g.pose().popPose();
            g.drawCenteredString(font, selected.name, width / 2, y + h + 6, GOLD);
            g.drawCenteredString(font, Component.translatable("duelhub.gacha.tear"), width / 2, y + h + 18, MUTED);
            hits.add(new Hit(0, 0, width, height, () -> { torn = true; tornAt = now; sound(best == 3 ? SoundEvents.ENDER_EYE_DEATH : SoundEvents.BOOK_PAGE_TURN, 1.2f); }, null, 0));
        } else {
            // eight cards in a row
            int n = pulls.size(), gap = 6, w = Math.min(64, (width - 40 - gap * (n - 1)) / n), h = w * 86 / 59;
            int x0 = width / 2 - (n * w + (n - 1) * gap) / 2, y = height / 2 - h / 2 - 8;
            for (int i = 0; i < n; i++) {
                Gacha.Pull p = pulls.get(i);
                long dealt = now - tornAt - i * 70L;
                if (dealt < 0) continue;
                int x = x0 + i * (w + gap);
                float in = Math.min(1f, dealt / 300f);
                int yy = (int) (y + (1 - in) * 40);
                if (!open[i]) {
                    if (p.tier() >= 2 || p.finish().equals("rainbow")) glow(g, x, yy, w, h, p.tier() == 3 || p.finish().equals("rainbow") ? rainbowColor(i) : TIER_COLOR[2], 3);
                    g.blit(CardImages.BACK, x, yy, w, h, 0, 0, 168, 246, 168, 246);
                    int k = i;
                    hits.add(new Hit(x, yy, w, h, () -> flip(k), null, 0));
                } else {
                    float f = Math.min(1f, (now - flippedAt[i]) / 220f); // the flip: grows from a sliver
                    g.pose().pushPose();
                    g.pose().translate(x + w / 2f, 0, 0); g.pose().scale(Math.max(0.05f, f), 1, 1); g.pose().translate(-(x + w / 2f), 0, 0);
                    card(g, p.code(), x, yy, w, h);
                    shine(g, p, x, yy, w, h, now);
                    g.pose().popPose();
                    g.drawCenteredString(font, Gacha.TIERS[p.tier()], x + w / 2, yy + h + 3, TIER_COLOR[p.tier()]);
                    if (p.isNew()) g.drawCenteredString(font, "NEW", x + w / 2, yy - 10, 0xFFFF6B6B);
                    hits.add(new Hit(x, yy, w, h, () -> {}, null, p.code()));
                }
            }
            boolean all = true;
            for (boolean o : open) all &= o;
            if (!all) button(g, width / 2 - 60, height - 30, 120, 18, Component.translatable("duelhub.gacha.flipAll").getString(), this::flipAll);
            else summary(g, y + h + 18);
        }
        if (spot != null) spotlight(g, now);
        g.pose().popPose();
    }

    private void flip(int i) {
        if (open[i]) return;
        open[i] = true; flippedAt[i] = System.currentTimeMillis();
        Gacha.Pull p = pulls.get(i);
        boolean big = p.tier() == 3 || p.finish().equals("rainbow");
        if (big) { spot = p; spotAt = System.currentTimeMillis(); sound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1f); }
        else sound(p.tier() == 2 ? SoundEvents.AMETHYST_BLOCK_CHIME : SoundEvents.ITEM_PICKUP, p.tier() == 2 ? 1f : 1.4f);
        boolean all = true;
        for (boolean o : open) all &= o;
        if (all) { Set<String> now = ProfileScreen.unlockedFrames(); framesGained = now.stream().filter(f -> !framesBefore.contains(f)).toList(); }
    }

    /** Flip the rest: the best one last, with its full effect. */
    private void flipAll() {
        List<Integer> rest = new ArrayList<>();
        for (int i = 0; i < open.length; i++) if (!open[i]) rest.add(i);
        rest.sort(java.util.Comparator.comparingInt(i -> pulls.get(i).tier() * 3 + (pulls.get(i).finish().equals("rainbow") ? 2 : pulls.get(i).finish().equals("foil") ? 1 : 0)));
        for (int k = 0; k < rest.size() - 1; k++) { open[rest.get(k)] = true; flippedAt[rest.get(k)] = System.currentTimeMillis(); }
        flip(rest.get(rest.size() - 1));
    }

    private void summary(GuiGraphics g, int y) {
        long fresh = pulls.stream().filter(Gacha.Pull::isNew).count();
        Gacha.Pull best = pulls.stream().max(java.util.Comparator.comparingInt(Gacha.Pull::tier)).orElse(pulls.get(0));
        g.drawCenteredString(font, Component.translatable("duelhub.gacha.done", fresh, db().name(best.code()), Gacha.TIERS[best.tier()]), width / 2, y, TEXT);
        if (!framesGained.isEmpty()) g.drawCenteredString(font, Component.translatable("duelhub.gacha.frames", String.join(", ", framesGained.stream().map(f -> Component.translatable("duelhub.frame." + f).getString()).toList())), width / 2, y + 12, GOLD);
        int by = y + (framesGained.isEmpty() ? 16 : 28);
        button(g, width / 2 - 124, by, 120, 18, Component.translatable("duelhub.gacha.again").getString(), () -> startOpening(selected));
        button(g, width / 2 + 4, by, 120, 18, Component.translatable("duelhub.gacha.back").getString(), () -> { pulls = null; search.visible = !showCollection; });
    }

    /** UR / rainbow: the card big in the middle, light rays turning behind it. */
    private void spotlight(GuiGraphics g, long now) {
        g.fill(0, 0, width, height, 0xE0080412);
        int cx = width / 2, cy = height / 2 - 6;
        boolean rb = spot.finish().equals("rainbow");
        g.pose().pushPose();
        g.pose().translate(cx, cy, 0);
        g.pose().mulPose(Axis.ZP.rotationDegrees((now - spotAt) / 40f));
        int len = Math.max(width, height);
        for (int i = 0; i < 12; i++) {
            g.pose().pushPose();
            g.pose().mulPose(Axis.ZP.rotationDegrees(i * 30));
            g.fill(-3, 0, 3, len, rb ? (rainbowColor(i) & 0x00FFFFFF) | 0x30000000 : 0x30FFE6A3);
            g.pose().popPose();
        }
        g.pose().popPose();
        float in = Math.min(1f, (now - spotAt) / 400f);
        int h = (int) (Math.min(height - 60, 220) * (0.6f + 0.4f * in)), w = h * 59 / 86;
        glow(g, cx - w / 2, cy - h / 2, w, h, rb ? rainbowColor(3) : TIER_COLOR[3], 6);
        ResourceLocation big = images.get(spot.code(), CardImages.Size.BIG);
        if (big != null) g.blit(big, cx - w / 2, cy - h / 2, w, h, 0, 0, 421, 614, 421, 614);
        else card(g, spot.code(), cx - w / 2, cy - h / 2, w, h);
        shine(g, spot, cx - w / 2, cy - h / 2, w, h, now);
        g.drawCenteredString(font, db().name(spot.code()), cx, cy + h / 2 + 6, 0xFFFFF4D6);
        g.drawCenteredString(font, Gacha.TIERS[spot.tier()] + (rb ? " · " + Component.translatable("duelhub.gacha.rainbow").getString() : "") + (spot.isNew() ? " · NEW!" : ""), cx, cy + h / 2 + 18, 0xFFE9B8FF);
        hits.add(new Hit(0, 0, width, height, () -> spot = null, null, 0));
    }

    /** Foil: a light band sweeping across; rainbow: a shifting colour wash. */
    private void shine(GuiGraphics g, Gacha.Pull p, int x, int y, int w, int h, long now) {
        if (p.finish().isEmpty()) return;
        if (p.finish().equals("rainbow")) g.fill(x, y, x + w, y + h, (rainbowColor((int) (now / 50)) & 0x00FFFFFF) | 0x38000000);
        int band = (int) ((now / 8) % (w + h * 2)) - h;
        g.enableScissor(x, y, x + w, y + h);
        for (int k = 0; k < 6; k++) g.fill(x + band + k * 2, y, x + band + k * 2 + 2, y + h, 0x22FFFFFF);
        g.disableScissor();
    }

    private void glow(GuiGraphics g, int x, int y, int w, int h, int color, int size) {
        for (int i = size; i > 0; i--) {
            int a = (int) (0x50 * (1 - i / (float) (size + 1)));
            g.fill(x - i, y - i, x + w + i, y + h + i, (color & 0x00FFFFFF) | (a << 24));
        }
    }

    @Override
    protected boolean scroll(double mx, double my, double sy) {
        if (pulls != null) return true;
        int dw = selected == null ? 0 : Math.max(150, width / 3);
        if (selected != null && !showCollection && mx > width - dw - 6) detailScroll = Math.max(0, Math.min(Math.max(0, detailRows - 1), detailScroll - (int) Math.signum(sy)));
        else scroll = Math.max(0, Math.min(Math.max(0, rows - 1), scroll - (int) Math.signum(sy)));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (pulls != null && key == 256) { if (spot != null) spot = null; else { pulls = null; search.visible = !showCollection; } return true; } // Esc closes the opening first
        return super.keyPressed(key, scan, mods);
    }
}
