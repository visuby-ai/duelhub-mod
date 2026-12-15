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
    private static final CardSearch.Query query = new CardSearch.Query();
    private static boolean filtersOpen;

    private EditBox search;
    private List<Integer> results = List.of();
    private int scroll, rows, total;
    private long typedAt;
    private boolean dirty = true;

    public DatabaseScreen() { super(Tab.DATABASE); }

    @Override
    protected void init() {
        search = addRenderableWidget(new EditBox(font, 8, TOP + 3, Math.max(80, width - Math.max(110, width / 4) - 28), 16, Tr.t("duelhub.db.search")));
        search.setHint(Tr.t("duelhub.db.search"));
        search.setValue(query.text);
        search.setResponder(s -> { query.text = s; typedAt = System.currentTimeMillis(); dirty = true; });
        setInitialFocus(search);
    }

    private void refresh() {
        CardSearch s = ClientData.search();
        if (s == null) return;
        List<CardDb.Card> found = s.find(query);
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
        int pw = Math.max(110, width / 4), gx = 8, gw = width - pw - 20, fy = TOP + 23, fw = Math.max(40, (gw - 8) / 3);
        button(g, 8, fy, fw, 14, Tr.s("duelhub.deck.filter") + (query.filtered() ? " •" : ""), () -> filtersOpen = !filtersOpen);
        button(g, 8 + fw + 4, fy, fw, 14, Tr.s("duelhub.db.sort." + query.sort.name().toLowerCase()) + (query.reverse ? " ▲" : " ▼"),
                () -> { query.sort = CardSearch.Sort.values()[(query.sort.ordinal() + 1) % CardSearch.Sort.values().length]; dirty = true; }, () -> { query.reverse = !query.reverse; dirty = true; });
        g.drawString(font, clip(Tr.s("duelhub.db.count", total), fw), 8 + 2 * (fw + 4), fy + 3, MUTED, false);
        int gy = TOP + 42;
        if (filtersOpen) gy += filters(g, gx, gy, gw, query, () -> dirty = true);
        int gh = height - gy - 6;
        rows = grid(g, results, gx, gy, gw, gh, 36, scroll, null, null, null);
        preview(g, width - pw - 6, TOP + 4, pw, height - TOP - 10);
        if (ClientData.search() == null) g.drawCenteredString(font, Tr.t("duelhub.step.loading"), gx + gw / 2, gy + 20, MUTED);
    }

    @Override
    protected boolean scroll(double mx, double my, double sy) {
        scroll = Math.max(0, Math.min(Math.max(0, rows - 2), scroll - (int) Math.signum(sy)));
        return true;
    }
}
