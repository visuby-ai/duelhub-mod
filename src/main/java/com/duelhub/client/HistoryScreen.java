package com.duelhub.client;

import com.duelhub.data.HistoryStore;
import com.duelhub.engine.ReplayData;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

/** Results of your duels, with replays of the recent ones. */
public class HistoryScreen extends HubScreen {
    private int scroll;
    private final SimpleDateFormat when = new SimpleDateFormat("d MMM HH:mm");

    public HistoryScreen() { super(Tab.HISTORY); }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        HistoryStore h = ClientData.history();
        List<HistoryStore.Entry> all = h.all();
        int x = Math.max(8, width / 2 - 220), w = Math.min(440, width - 16), y = TOP + 8;
        long win = all.stream().filter(e -> "win".equals(e.result)).count(), lose = all.stream().filter(e -> "lose".equals(e.result)).count();
        g.drawString(font, Component.translatable("duelhub.hist.title"), x, y, GOLD, false);
        if (!all.isEmpty()) g.drawString(font, Component.translatable("duelhub.hist.stats", all.size(), win, lose, Math.round(100.0 * win / all.size())), x, y + 12, TEXT, false);
        else g.drawString(font, Component.translatable("duelhub.hist.empty"), x, y + 12, MUTED, false);
        if (!all.isEmpty()) button(g, x + w - 70, y, 70, 14, Component.translatable("duelhub.hist.clear").getString(), () -> { h.clear(); scroll = 0; });
        int rowH = 16, top = y + 30, visible = (height - top - 6) / rowH;
        g.enableScissor(x, top, x + w, height - 4);
        for (int i = 0; i < visible + 1; i++) {
            int idx = all.size() - 1 - (scroll + i);
            if (idx < 0) break;
            HistoryStore.Entry e = all.get(idx);
            int ry = top + i * rowH;
            g.fill(x, ry, x + w, ry + rowH - 2, i % 2 == 0 ? 0x661B2433 : 0x33101826);
            int color = "win".equals(e.result) ? GLOW : "lose".equals(e.result) ? RED : MUTED;
            g.drawString(font, Component.translatable("duelhub.hist." + e.result), x + 4, ry + 3, color, false);
            String line = clip((e.opponent == null ? "?" : e.opponent) + (e.level != null ? " · " + Component.translatable("duelhub.level." + e.level).getString() : "")
                    + (e.deck != null ? " · " + e.deck : "") + " · " + Component.translatable("duelhub.hist.turns", e.turns).getString(), w - 150);
            g.drawString(font, line, x + 44, ry + 3, TEXT, false);
            g.drawString(font, when.format(new Date(e.at)), x + w - 104, ry + 3, MUTED, false);
            if (e.replay != null) button(g, x + w - 26, ry, 24, rowH - 2, "▶", () -> {
                ReplayData r = h.replay(e);
                if (r != null) minecraft.setScreen(new DuelScreen(r));
            });
        }
        g.disableScissor();
    }

    @Override
    protected boolean scroll(double mx, double my, double sy) {
        scroll = Math.max(0, Math.min(Math.max(0, ClientData.history().all().size() - 3), scroll - (int) Math.signum(sy) * 2));
        return true;
    }
}
