package com.duelhub.client;

import com.duelhub.data.CardDb;
import com.duelhub.data.CardSearch;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** The card database: search, filter and read every card. */
public class DatabaseScreen extends HubScreen {
    static String lastQuery = "";
    static CardSearch.Kind lastKind = CardSearch.Kind.ALL;
    static int lastAttr = 0;
    static CardSearch.Sort lastSort = CardSearch.Sort.TYPE;

    private EditBox search;
    private List<Integer> results = List.of();
    private int scroll, rows, total;
    private long typedAt;
    private boolean dirty = true;

    public DatabaseScreen() { super(Tab.DATABASE); }

    @Override
    protected void init() {
        search = addRenderableWidget(new EditBox(font, 8, TOP + 4, Math.min(220, width / 3), 16, Component.translatable("duelhub.db.search")));
        search.setHint(Component.translatable("duelhub.db.search"));
        search.setValue(lastQuery);
        search.setResponder(s -> { lastQuery = s; typedAt = System.currentTimeMillis(); dirty = true; });
        setInitialFocus(search);
    }

    private void refresh() {
        CardSearch s = ClientData.search();
        if (s == null) return;
        List<CardDb.Card> found = s.find(lastQuery, lastKind, lastAttr, lastSort);
        total = found.size();
        List<Integer> codes = new ArrayList<>(found.size());
        for (CardDb.Card c : found) codes.add(c.code);
        results = codes;
        scroll = 0;
        dirty = false;
    }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        if (dirty && System.currentTimeMillis() - typedAt > 150) refresh(); // search after typing pauses
        int pw = Math.max(130, width / 4), gx = 8, gy = TOP + 44, gw = width - pw - 20, gh = height - gy - 6;
        int fx = 8 + Math.min(220, width / 3) + 6;
        String kind = Component.translatable("duelhub.db.kind." + lastKind.name().toLowerCase()).getString();
        button(g, fx, TOP + 4, 70, 16, kind, () -> { lastKind = CardSearch.Kind.values()[(lastKind.ordinal() + 1) % CardSearch.Kind.values().length]; dirty = true; });
        String attr = lastAttr == 0 ? Component.translatable("duelhub.db.anyAttr").getString() : CardSearch.attribute(lastAttr);
        button(g, fx + 74, TOP + 4, 60, 16, attr, () -> { lastAttr = lastAttr == 0 ? 1 : lastAttr >= 64 ? 0 : lastAttr << 1; dirty = true; });
        String sort = Component.translatable("duelhub.db.sort." + lastSort.name().toLowerCase()).getString();
        button(g, fx + 138, TOP + 4, 70, 16, sort, () -> { lastSort = CardSearch.Sort.values()[(lastSort.ordinal() + 1) % CardSearch.Sort.values().length]; dirty = true; });
        g.drawString(font, Component.translatable("duelhub.db.count", total), 8, TOP + 28, MUTED, false);
        rows = grid(g, results, gx, gy, gw, gh, 36, scroll, null, null, null);
        preview(g, width - pw - 6, TOP + 4, pw, height - TOP - 10);
        if (ClientData.search() == null) g.drawCenteredString(font, Component.translatable("duelhub.step.loading"), gx + gw / 2, gy + 20, MUTED);
    }

    @Override
    protected boolean scroll(double mx, double my, double sy) {
        scroll = Math.max(0, Math.min(Math.max(0, rows - 2), scroll - (int) Math.signum(sy)));
        return true;
    }
}
