package com.duelhub.client;

import com.duelhub.data.CardDb;
import com.duelhub.data.CardSearch;
import com.duelhub.data.Strings;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * The Duel Hub screens share a tab bar (like the website's menu) and a few drawing helpers:
 * card grids that draw only the visible rows, the card preview panel and simple buttons.
 */
public abstract class HubScreen extends Screen {
    protected static final int GOLD = 0xFFE6BD69, TEXT = 0xFFE8EEF7, MUTED = 0xFF9FB3C8, PANEL = 0xEE0F1A2B, LINE = 0xFF2C4560, GLOW = 0xFF7DFFA3, RED = 0xFFFF6B6B;
    protected static final int TOP = 24; // below the tab bar

    public enum Tab {
        DUEL("duelhub.tab.duel", DuelMenuScreen::new), DATABASE("duelhub.tab.database", DatabaseScreen::new), DECKS("duelhub.tab.decks", DeckScreen::new),
        GACHA("duelhub.tab.gacha", GachaScreen::new), PROFILE("duelhub.tab.profile", ProfileScreen::new), HISTORY("duelhub.tab.history", HistoryScreen::new);
        final String key; final Supplier<Screen> make;
        Tab(String key, Supplier<Screen> make) { this.key = key; this.make = make; }
    }

    protected record Hit(int x, int y, int w, int h, Runnable click, Runnable right, int code) {
        boolean in(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    }
    protected final List<Hit> hits = new ArrayList<>();
    protected final CardImages images = ClientData.images();
    private final Tab tab;

    // preview panel
    private int previewCode = -1, previewScroll;
    private boolean previewThai;
    private List<FormattedCharSequence> previewLines = List.of();
    protected int hoverCode;
    /** Pointing at a card shows it (false: only clicking does). */
    protected boolean hoverPreview = true;
    protected int previewed() { return previewCode; }

    protected HubScreen(Tab tab) {
        super(Tr.t(tab.key));
        this.tab = tab;
    }

    protected CardDb db() { return ClientData.data().cards(); }

    /** Minecraft draws this first, then the text boxes and buttons on top: the tab content goes here. */
    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        g.fill(0, 0, width, height, 0xFF0A0F18); // a plain backdrop, no world blur: cheaper
        images.tick();
        hits.clear();
        tabs(g);
        renderTab(g, mx, my, pt);
        hoverCode = 0;
        for (int i = hits.size() - 1; i >= 0; i--) { Hit h = hits.get(i); if (h.code() > 0 && h.in(mx, my)) { hoverCode = h.code(); break; } }
    }

    @Override
    public final void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        afterRender(g, mx, my);
    }

    protected abstract void renderTab(GuiGraphics g, int mx, int my, float pt);
    protected void afterRender(GuiGraphics g, int mx, int my) {}

    private void tabs(GuiGraphics g) {
        g.fill(0, 0, width, 20, 0xFF101317);
        int all = 0;
        for (Tab t : Tab.values()) all += font.width(Tr.t(t.key).getString()) + 12;
        boolean roomy = all + 64 + 40 <= width;
        int pad = all + 40 <= width ? 12 : 6;
        if (roomy) g.drawString(font, "DUEL HUB", 6, 6, GOLD, false);
        int x = roomy ? 64 : 2;
        for (Tab t : Tab.values()) {
            String label = Tr.t(t.key).getString();
            int w = font.width(label) + pad;
            boolean on = t == tab;
            if (on) g.fill(x + 4, 18, x + w - 4, 20, GOLD);
            g.drawString(font, label, x + pad / 2, 6, on ? TEXT : MUTED, false);
            if (!on) hits.add(new Hit(x, 0, w, 20, () -> minecraft.setScreen(t.make.get()), null, 0));
            x += w;
        }
        String lang = Strings.thai ? "ไทย" : "EN";
        button(g, width - 34, 3, 30, 14, lang, () -> { ClientSettings.toggleThai(); previewCode = -1; });
    }

    // ---------------------------------------------------------------- helpers

    /** The filter drawer of the database and the deck builder: left click next value, right click previous. Returns its height. */
    protected int filters(GuiGraphics g, int x, int y, int w, CardSearch.Query q, Runnable changed) {
        int bw = (w - 4) / 3, h = 13;
        String any = Tr.s("duelhub.filter.any");
        filter(g, x, y, bw, h, Tr.s("duelhub.db.kind." + q.kind.name().toLowerCase()), d -> q.kind = CardSearch.Kind.values()[Math.floorMod(q.kind.ordinal() + d, 5)], changed);
        int attr = q.attribute == 0 ? 0 : Integer.numberOfTrailingZeros(q.attribute) + 1;
        filter(g, x + bw + 2, y, bw, h, attr == 0 ? Tr.s("duelhub.db.anyAttr") : CardSearch.attribute(q.attribute), d -> { int n = Math.floorMod(attr + d, 8); q.attribute = n == 0 ? 0 : 1 << (n - 1); }, changed);
        filter(g, x + 2 * (bw + 2), y, bw, h, q.monsterType == 0 ? Tr.s("duelhub.filter.type") : CardSearch.MONSTER_NAMES[q.monsterType], d -> q.monsterType = Math.floorMod(q.monsterType + d, CardSearch.MONSTER_BITS.length), changed);
        y += h + 2;
        filter(g, x, y, bw, h, "Lv ≥ " + (q.levelMin < 0 ? any : q.levelMin), d -> q.levelMin = Math.floorMod(q.levelMin + 1 + d, 14) - 1, changed);
        filter(g, x + bw + 2, y, bw, h, "Lv ≤ " + (q.levelMax < 0 ? any : q.levelMax), d -> q.levelMax = Math.floorMod(q.levelMax + 1 + d, 14) - 1, changed);
        button(g, x + 2 * (bw + 2), y, bw, h, Tr.s("duelhub.filter.reset"), () -> { q.clearFilters(); changed.run(); });
        y += h + 2;
        filter(g, x, y, bw, h, "ATK ≥ " + (q.atkMin < 0 ? any : q.atkMin), d -> q.atkMin = atkStep(q.atkMin, d), changed);
        filter(g, x + bw + 2, y, bw, h, "ATK ≤ " + (q.atkMax < 0 ? any : q.atkMax), d -> q.atkMax = atkStep(q.atkMax, d), changed);
        return 3 * (h + 2) + 2;
    }
    private static int atkStep(int v, int d) { int n = Math.floorMod((v < 0 ? 0 : v / 500 + 1) + d, 12); return n == 0 ? -1 : (n - 1) * 500; }
    private void filter(GuiGraphics g, int x, int y, int w, int h, String label, IntConsumer step, Runnable changed) {
        button(g, x, y, w, h, label, () -> { step.accept(1); changed.run(); }, () -> { step.accept(-1); changed.run(); });
    }

    protected void button(GuiGraphics g, int x, int y, int w, int h, String label, Runnable click) { button(g, x, y, w, h, label, click, null); }
    protected void button(GuiGraphics g, int x, int y, int w, int h, String label, Runnable click, Runnable right) {
        g.fill(x, y, x + w, y + h, 0xFF1F2B3D);
        outline(g, x, y, w, h, 0xFF46607F);
        g.drawCenteredString(font, clip(label, w - 4), x + w / 2, y + (h - 8) / 2, TEXT);
        hits.add(new Hit(x, y, w, h, click, right, 0));
    }

    protected void outline(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x - 1, y - 1, x + w + 1, y, color); g.fill(x - 1, y + h, x + w + 1, y + h + 1, color);
        g.fill(x - 1, y, x, y + h, color); g.fill(x + w, y, x + w + 1, y + h, color);
    }

    protected String clip(String s, int w) { return font.width(s) <= w ? s : font.plainSubstrByWidth(s, Math.max(0, w - font.width("…"))) + "…"; }

    /** A card picture (or its name while the picture loads). */
    protected void card(GuiGraphics g, int code, int x, int y, int w, int h) {
        ResourceLocation tex = images.get(code, CardImages.Size.SMALL);
        if (tex != null) g.blit(tex, x, y, w, h, 0, 0, 168, 246, 168, 246);
        else { g.fill(x, y, x + w, y + h, 0xFF2A3550); if (w > 24) g.drawWordWrap(font, Component.literal(db().name(code)), x + 2, y + 2, w - 4, TEXT); }
    }

    /**
     * A scrolling grid of cards; only rows on screen are drawn. Returns the number of rows (for the scroll limit).
     * click / right get the index in the list.
     */
    protected int grid(GuiGraphics g, List<Integer> codes, int x, int y, int w, int h, int cw, int scrollRow, IntConsumer click, IntConsumer right, int[] mark) {
        int ch = cw * 86 / 59, gap = 3, per = Math.max(1, (w + gap) / (cw + gap)), rows = (codes.size() + per - 1) / per;
        int visible = h / (ch + gap) + 1;
        g.enableScissor(x, y, x + w, y + h);
        for (int r = scrollRow; r < Math.min(rows, scrollRow + visible); r++) {
            for (int k = 0; k < per; k++) {
                int i = r * per + k;
                if (i >= codes.size()) break;
                int cx = x + k * (cw + gap), cy = y + (r - scrollRow) * (ch + gap);
                card(g, codes.get(i), cx, cy, cw, ch);
                if (mark != null && i < mark.length && mark[i] != 0) outline(g, cx, cy, cw, ch, mark[i]);
                int idx = i;
                if (cy + ch > y && cy < y + h) hits.add(new Hit(cx, Math.max(cy, y), cw, Math.min(cy + ch, y + h) - Math.max(cy, y),
                        click == null ? () -> showPreview(codes.get(idx)) : () -> { showPreview(codes.get(idx)); click.accept(idx); },
                        right == null ? null : () -> right.accept(idx), codes.get(i)));
            }
        }
        g.disableScissor();
        return rows;
    }

    /** The card's picture and text in a column. */
    protected void preview(GuiGraphics g, int x, int y, int w, int h) {
        if (hoverCode > 0 && hoverPreview) showPreview(hoverCode);
        g.fill(x, y, x + w, y + h, 0xF00C1424);
        if (previewCode <= 0) { g.drawWordWrap(font, Tr.t("duelhub.ui.hover"), x + 4, y + 6, w - 8, MUTED); return; }
        if (previewThai != Strings.thai || previewW != w) {
            previewW = w;
            int c = previewCode; previewCode = -1; showPreview(c);
        }
        int iw = Math.min(w - 8, (h / 2) * 59 / 86), ih = iw * 86 / 59;
        ResourceLocation big = images.get(previewCode, CardImages.Size.BIG);
        int ix = x + (w - iw) / 2;
        if (big != null) g.blit(big, ix, y + 4, iw, ih, 0, 0, 421, 614, 421, 614);
        else card(g, previewCode, ix, y + 4, iw, ih);
        int ty = y + 8 + ih, visible = (y + h - ty - 2) / 10;
        g.enableScissor(x, ty, x + w, y + h);
        for (int i = previewScroll; i < previewLines.size() && i < previewScroll + visible + 1; i++)
            g.drawString(font, previewLines.get(i), x + 4, ty + (i - previewScroll) * 10, i == 0 ? GOLD : TEXT, false);
        g.disableScissor();
        hits.add(new Hit(x, ty, w, y + h - ty, () -> {}, null, -1)); // scroll target
        previewArea = new int[]{x, ty, w, y + h - ty};
    }
    private int[] previewArea;
    private int previewW = 140;

    protected void showPreview(int code) {
        if (code <= 0 || (code == previewCode && previewThai == Strings.thai)) return;
        previewCode = code; previewScroll = 0; previewThai = Strings.thai;
        CardDb.Card c = db().get(code);
        int w = previewW;
        previewLines = c == null ? List.of() : font.split(Component.literal(c.name + "\n" + CardSearch.kindLine(c) + "\n\n" + c.text(Strings.thai)), w - 8);
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true; // text boxes and other widgets first
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (!h.in(mx, my)) continue;
            if (button == 0 && h.click() != null) { h.click().run(); return true; }
            if (button == 1 && h.right() != null) { h.right().run(); return true; }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (previewArea != null && mx >= previewArea[0] && mx < previewArea[0] + previewArea[2] && my >= previewArea[1]) {
            previewScroll = Math.max(0, Math.min(Math.max(0, previewLines.size() - 4), previewScroll - (int) Math.signum(sy) * 2));
            return true;
        }
        return scroll(mx, my, sy) || super.mouseScrolled(mx, my, sx, sy);
    }
    protected boolean scroll(double mx, double my, double sy) { return false; }

    @Override
    public boolean isPauseScreen() { return false; }
}
