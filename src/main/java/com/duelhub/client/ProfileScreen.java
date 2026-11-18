package com.duelhub.client;

import com.duelhub.data.CardDb;
import com.duelhub.data.Gacha;
import com.duelhub.data.HistoryStore;
import com.duelhub.data.ProfileStore;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Your profile: a title, a card as your picture, and a frame unlocked by the gacha collection. */
public class ProfileScreen extends HubScreen {
    private EditBox title, search;
    private ProfileStore.Profile draft;
    private List<Integer> results = List.of();
    private int scroll, rows;
    private String query = "";

    public ProfileScreen() { super(Tab.PROFILE); }

    /** [now, goal] per frame, from the gacha collection (same rules as the website). */
    static int[] progress(String frame) {
        Gacha g = ClientData.gacha();
        Gacha.Collection c = g == null ? new Gacha.Collection() : g.collection();
        int foil = 0, rainbow = 0;
        for (int[] x : c.cards.values()) { if (x[1] > 0) foil++; if (x[2] > 0) rainbow++; }
        return switch (frame) {
            case "silver" -> new int[]{c.opened, 1};
            case "foil" -> new int[]{foil, 1};
            case "ultra" -> new int[]{c.ur, 1};
            case "emerald" -> new int[]{c.cards.size(), 100};
            case "ice" -> new int[]{c.cards.containsKey(900100001) ? 1 : 0, 1};
            case "rainbow" -> new int[]{rainbow, 1};
            case "legend" -> new int[]{c.opened, 100};
            default -> new int[]{1, 1};
        };
    }

    public static Set<String> unlockedFrames() {
        Set<String> s = new LinkedHashSet<>();
        for (String f : Avatars.FRAMES) { int[] p = progress(f); if (p[0] >= p[1]) s.add(f); }
        return s;
    }

    @Override
    protected void init() {
        if (draft == null) {
            ProfileStore.Profile p = ClientData.profile().get();
            draft = new ProfileStore.Profile(); draft.title = p.title; draft.avatar = p.avatar; draft.frame = p.frame;
        }
        title = addRenderableWidget(new EditBox(font, 96, TOP + 30, Math.min(200, width - 110), 16, Component.translatable("duelhub.profile.title")));
        title.setMaxLength(24); title.setValue(draft.title); title.setHint(Component.translatable("duelhub.profile.titleHint"));
        title.setResponder(s -> draft.title = s);
        search = addRenderableWidget(new EditBox(font, 8, TOP + 150, 160, 16, Component.translatable("duelhub.db.search")));
        search.setHint(Component.translatable("duelhub.profile.searchHint"));
        search.setResponder(s -> { query = s; refresh(); });
        refresh();
    }

    private void refresh() {
        List<Integer> out = new ArrayList<>();
        if (ClientData.search() != null) {
            for (CardDb.Card c : ClientData.search().find(query, com.duelhub.data.CardSearch.Kind.MONSTER, 0, com.duelhub.data.CardSearch.Sort.TYPE)) {
                out.add(c.code);
                if (out.size() >= 120) break;
            }
        }
        results = out; scroll = 0;
    }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        Set<String> unlocked = unlockedFrames();
        if (!unlocked.contains(draft.frame)) draft.frame = "gold";
        String name = minecraft.getUser().getName();
        Avatars.draw(g, font, draft.avatar, name, draft.frame, 8, TOP + 8, 80);
        g.drawString(font, name, 96, TOP + 10, GOLD, false);
        List<HistoryStore.Entry> h = ClientData.history().all();
        long win = h.stream().filter(e -> "win".equals(e.result)).count();
        if (!h.isEmpty()) g.drawString(font, Component.translatable("duelhub.hist.stats", h.size(), win, h.stream().filter(e -> "lose".equals(e.result)).count(), Math.round(100.0 * win / h.size())), 96, TOP + 52, MUTED, false);
        button(g, 96, TOP + 66, 70, 16, Component.translatable("duelhub.deck.save").getString(), () -> ClientData.profile().save(draft));
        if (draft.avatar != 0) button(g, 170, TOP + 66, 90, 16, Component.translatable("duelhub.profile.noPicture").getString(), () -> draft.avatar = 0);
        // frames
        g.drawString(font, Component.translatable("duelhub.profile.frames", unlocked.size(), Avatars.FRAMES.length), 8, TOP + 96, TEXT, false);
        int fx = 8;
        for (String f : Avatars.FRAMES) {
            boolean ok = unlocked.contains(f);
            Avatars.draw(g, font, draft.avatar, name, ok ? f : "silver", fx, TOP + 108, 28);
            if (!ok) g.fill(fx, TOP + 108, fx + 28, TOP + 136, 0xA0000000);
            if (f.equals(draft.frame)) outline(g, fx, TOP + 108, 28, 28, GOLD);
            int[] p = progress(f);
            String tip = Component.translatable("duelhub.frame." + f).getString() + (ok ? "" : " · " + Component.translatable("duelhub.frameHow." + f).getString() + (p[1] > 1 ? " (" + p[0] + "/" + p[1] + ")" : ""));
            if (mx >= fx && mx < fx + 28 && my >= TOP + 108 && my < TOP + 136) g.drawString(font, clip(tip, width - 16), 8, TOP + 138, ok ? GOLD : MUTED, false);
            hits.add(new Hit(fx, TOP + 108, 28, 28, ok ? () -> draft.frame = f : () -> {}, null, 0));
            fx += 32;
        }
        // pick a card as the picture
        int gy = TOP + 170;
        rows = grid(g, results, 8, gy, width - 16, height - gy - 4, 30, scroll, i -> draft.avatar = results.get(i), null, null);
    }

    @Override
    protected boolean scroll(double mx, double my, double sy) {
        scroll = Math.max(0, Math.min(Math.max(0, rows - 1), scroll - (int) Math.signum(sy)));
        return true;
    }

    @Override
    public void removed() { ClientData.profile().save(draft); super.removed(); }
}
