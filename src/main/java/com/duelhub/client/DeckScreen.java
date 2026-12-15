package com.duelhub.client;

import com.duelhub.DuelHub;
import com.duelhub.data.CardDb;
import com.duelhub.data.CardSearch;
import com.duelhub.data.DeckStore;
import com.duelhub.data.OfficialMap;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Build and keep decks, laid out like the website (and Master Duel): the chosen card on the left, the deck as small
 * cards in the middle, the card list on the right. Click shows a card; double-click, right-click, the small + / − or
 * dragging moves it in or out of the deck. Shift puts it in the Side Deck.
 */
public class DeckScreen extends HubScreen {
    private static String lastDeckId;
    private static final CardSearch.Query query = new CardSearch.Query();
    private static boolean filtersOpen;

    private enum Zone { LIST, MAIN, EXTRA, SIDE }
    private record Cell(int x, int y, int w, int h, int code, Zone zone) { boolean in(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; } }

    private DeckStore.Deck deck;
    private boolean unsaved, dirty = true, menuOpen;
    private EditBox name, search;
    private List<CardDb.Card> results = List.of();
    private final List<Cell> cells = new ArrayList<>();
    private int scrollDeck, deckHeight, deckView, scrollList, listRows;
    private long typedAt;
    private String message = "";
    private int messageColor = MUTED;
    // mouse: double-click and dragging
    private Cell pressed;
    private double pressX, pressY;
    private boolean dragging;
    private int lastCode; private Zone lastZone; private long lastClick;
    // sample hand: the shuffled Main Deck and how many are drawn
    private List<Integer> sample;
    private int drawn;
    // layout
    private int leftW, midX, midW, listX, listW;

    public DeckScreen() { super(Tab.DECKS); hoverPreview = false; }

    private DeckStore store() { return ClientData.decks(); }

    @Override
    protected void init() {
        if (deck == null) {
            DeckStore.Deck d = lastDeckId == null ? null : store().get(lastDeckId);
            if (d == null && !store().all().isEmpty()) d = store().all().get(0);
            deck = d == null ? new DeckStore.Deck() : d.copy();
        }
        leftW = Math.max(96, Math.min(170, width / 5));
        listW = Math.max(116, Math.min(240, width * 3 / 10));
        listX = width - listW - 4;
        midX = leftW + 8;
        midW = listX - midX - 4;
        int bw = 44;
        name = addRenderableWidget(new EditBox(font, midX + 15, TOP + 3, Math.max(40, midW - 30 - 2 * (bw + 3)), 16, Tr.t("duelhub.deck.name")));
        name.setMaxLength(40);
        name.setValue(deck.name);
        name.setResponder(s -> { if (!s.equals(deck.name)) { deck.name = s; unsaved = true; } });
        search = addRenderableWidget(new EditBox(font, listX, TOP + 3, listW - 52, 16, Tr.t("duelhub.db.search")));
        search.setHint(Tr.t("duelhub.db.search"));
        search.setValue(query.text);
        search.setResponder(s -> { query.text = s; typedAt = System.currentTimeMillis(); dirty = true; });
    }

    private void refresh() {
        CardSearch s = ClientData.search();
        if (s == null) return;
        results = s.find(query);
        scrollList = 0; dirty = false;
    }

    private void say(String key, int color, Object... args) { message = Tr.s(key, args); messageColor = color; }

    private void open(DeckStore.Deck d) { deck = d; name.setValue(d.name); scrollDeck = 0; sample = null; message = ""; }

    private void switchDeck(int step) {
        List<DeckStore.Deck> all = store().all();
        if (all.isEmpty()) return;
        keepWork();
        int i = 0;
        for (int k = 0; k < all.size(); k++) if (all.get(k).id.equals(deck.id)) i = k;
        open(all.get(Math.floorMod(i + step, all.size())).copy());
        lastDeckId = deck.id; unsaved = false;
    }

    private void save() { store().put(deck); lastDeckId = deck.id; unsaved = false; say("duelhub.deck.saved", GLOW); }
    private void keepWork() { if (unsaved && !(deck.main.isEmpty() && deck.extra.isEmpty())) { store().put(deck); lastDeckId = deck.id; unsaved = false; } }

    private void add(int code, boolean side) {
        CardDb.Card c = db().get(code);
        if (c == null) return;
        String why = DeckStore.canAdd(deck, c, db());
        if (why != null) { say(why, RED); return; }
        if (side) { if (deck.side.size() >= 15) { say("duelhub.deck.full", RED); return; } deck.side.add(code); }
        else if (c.isExtra()) deck.extra.add(code); else deck.main.add(code);
        unsaved = true; message = "";
        Sfx.play("move");
    }

    private void remove(int code, Zone zone) {
        List<Integer> l = zone == Zone.EXTRA ? deck.extra : zone == Zone.SIDE ? deck.side : deck.main;
        if (l.remove((Integer) code)) { unsaved = true; message = ""; Sfx.play("draw"); }
    }

    private int copies(int code) { return Collections.frequency(deck.main, code) + Collections.frequency(deck.extra, code) + Collections.frequency(deck.side, code); }

    /** Monsters (high levels first), then Spells, then Traps; the same card together. */
    private List<Integer> sorted(List<Integer> l) {
        List<Integer> s = new ArrayList<>(l);
        s.sort(Comparator.comparingInt((Integer c) -> { CardDb.Card x = db().get(c); return x == null ? 9 : x.isMonster() ? 0 : (x.type & 2) != 0 ? 1 : 2; })
                .thenComparingInt(c -> { CardDb.Card x = db().get(c); return x == null || !x.isMonster() ? 0 : -x.level(); }).thenComparing(c -> db().name(c)));
        return s;
    }

    // ---------------------------------------------------------------- drawing

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        if (db() == null) { g.drawCenteredString(font, Tr.t("duelhub.menu.needData"), width / 2, height / 2, MUTED); return; }
        if (dirty && System.currentTimeMillis() - typedAt > 150) refresh();
        cells.clear();
        detail(g);
        deckPane(g, mx, my);
        listPane(g, mx, my);
        if (menuOpen) menu(g);
        if (sample != null) sampleHand(g);
    }

    private void detail(GuiGraphics g) {
        int code = previewed();
        preview(g, 4, TOP + 3, leftW, height - TOP - (code > 0 ? 27 : 7));
        if (code <= 0) return;
        int y = height - 21, n = copies(code), third = (leftW - 4) / 3;
        Zone z = deck.extra.contains(code) ? Zone.EXTRA : deck.main.contains(code) ? Zone.MAIN : Zone.SIDE;
        button(g, 5, y, third, 16, "−1", () -> remove(code, z));
        g.drawCenteredString(font, n + "/3", 4 + leftW / 2, y + 4, n > 0 ? GOLD : MUTED);
        button(g, 3 + leftW - third, y, third, 16, "+1", () -> add(code, hasShiftDown()));
    }

    private void deckPane(GuiGraphics g, int mx, int my) {
        int bw = 44, x = midX, r = midX + midW;
        button(g, x, TOP + 3, 13, 16, "<", () -> switchDeck(-1));
        button(g, r - 2 * (bw + 3) - 13, TOP + 3, 13, 16, ">", () -> switchDeck(1));
        button(g, r - 2 * bw - 3, TOP + 3, bw, 16, Tr.s("duelhub.deck.save"), this::save);
        button(g, r - bw, TOP + 3, bw, 16, Tr.s("duelhub.deck.menu"), () -> menuOpen = !menuOpen);
        List<String[]> problems = DeckStore.problems(deck, db());
        String status = !message.isEmpty() ? message : (unsaved ? "* " : "") + (problems.isEmpty() ? Tr.s("duelhub.deck.ok") : Tr.s(problems.get(0)[0], (Object[]) java.util.Arrays.copyOfRange(problems.get(0), 1, problems.get(0).length)));
        g.drawString(font, clip(status, midW), x, TOP + 23, !message.isEmpty() ? messageColor : problems.isEmpty() ? GLOW : RED, false);

        int top = TOP + 34, view = height - top - 5;
        // ten cards a row like the game; more when the window is too low to show the whole deck that way
        int per = 10;
        while (per < 16 && heightOf(per) > view) per++;
        if (heightOf(per) > view) per = 10; // scroll instead
        deckHeight = heightOf(per); deckView = view;
        scrollDeck = Math.max(0, Math.min(scrollDeck, deckHeight - view));
        g.fill(x, top, r, top + view, 0xFF0D131D);
        g.enableScissor(x, top, r, top + view);
        int y = top + 2 - scrollDeck;
        y = zone(g, mx, my, Zone.MAIN, sorted(deck.main), y, per, top, top + view);
        y = zone(g, mx, my, Zone.EXTRA, sorted(deck.extra), y, per, top, top + view);
        if (!deck.side.isEmpty()) zone(g, mx, my, Zone.SIDE, sorted(deck.side), y, per, top, top + view);
        g.disableScissor();
        if (dragging && pressed != null && pressed.zone() == Zone.LIST) outline(g, x, top, midW, view, GOLD);
    }

    private int cardW(int per) { return (midW - 6 - (per - 1) * 2) / per; }
    private int rowsH(int n, int per) { return 14 + Math.max(1, (n + per - 1) / per) * (cardW(per) * 86 / 59 + 2) + 4; }
    private int heightOf(int per) { return 4 + rowsH(deck.main.size(), per) + rowsH(deck.extra.size(), per) + (deck.side.isEmpty() ? 0 : rowsH(deck.side.size(), per)); }

    private int zone(GuiGraphics g, int mx, int my, Zone z, List<Integer> cards, int y, int per, int top, int bottom) {
        int x = midX + 3, cw = cardW(per), ch = cw * 86 / 59, n = cards.size();
        boolean ok = z == Zone.MAIN ? n >= 40 && n <= 60 : n <= 15;
        String title = z == Zone.MAIN ? "Main Deck" : z == Zone.EXTRA ? "Extra Deck" : "Side Deck";
        g.drawString(font, title, x, y + 2, TEXT, false);
        g.drawString(font, Integer.toString(n), x + font.width(title) + 5, y + 2, ok ? GOLD : RED, false);
        if (z == Zone.MAIN) {
            int[] k = new int[3];
            for (int c : cards) { CardDb.Card d = db().get(c); if (d != null) k[d.isMonster() ? 0 : (d.type & 2) != 0 ? 1 : 2]++; }
            String mix = Tr.s("duelhub.deck.mix", k[0], k[1], k[2]);
            if (font.width(title) + font.width(mix) + 40 < midW) g.drawString(font, mix, midX + midW - 4 - font.width(mix), y + 2, MUTED, false);
        }
        y += 14;
        if (n == 0) g.drawCenteredString(font, clip(Tr.s(z == Zone.MAIN ? "duelhub.deck.emptyMain" : "duelhub.deck.emptyExtra"), midW - 8), midX + midW / 2, y + ch / 2 - 4, MUTED);
        for (int i = 0; i < n; i++) {
            int cx = x + (i % per) * (cw + 2), cy = y + (i / per) * (ch + 2);
            if (cy + ch <= top || cy >= bottom) continue;
            cell(g, mx, my, cx, cy, cw, ch, cards.get(i), z, top, bottom);
        }
        return y + Math.max(1, (n + per - 1) / per) * (ch + 2) + 4;
    }

    private void cell(GuiGraphics g, int mx, int my, int x, int y, int w, int h, int code, Zone z, int top, int bottom) {
        card(g, code, x, y, w, h);
        Cell c = new Cell(x, Math.max(y, top), w, Math.min(y + h, bottom) - Math.max(y, top), code, z);
        cells.add(c);
        if (code == previewed()) outline(g, x, y, w, h, GOLD);
        if (dragging || menuOpen || sample != null || !c.in(mx, my)) return;
        g.fill(x, y, x + w, y + h, 0x28FFFFFF);
        int s = Math.min(12, w / 2 + 1);
        g.fill(x + w - s, y, x + w, y + s, z == Zone.LIST ? 0xFF2E9E57 : 0xFFB53A3A);
        g.drawCenteredString(font, z == Zone.LIST ? "+" : "−", x + w - s / 2, y + (s - 8) / 2, 0xFFFFFFFF);
    }

    private void listPane(GuiGraphics g, int mx, int my) {
        button(g, listX + listW - 49, TOP + 3, 49, 16, Tr.s("duelhub.deck.filter") + (query.filtered() ? " •" : ""), () -> filtersOpen = !filtersOpen);
        int y = TOP + 22, half = (listW - 2) / 2;
        button(g, listX, y, half, 13, Tr.s("duelhub.db.sort." + query.sort.name().toLowerCase()) + (query.reverse ? " ▲" : " ▼"),
                () -> { query.sort = CardSearch.Sort.values()[(query.sort.ordinal() + 1) % CardSearch.Sort.values().length]; dirty = true; }, () -> { query.reverse = !query.reverse; dirty = true; });
        g.drawString(font, clip(Tr.s("duelhub.db.count", results.size()), half - 4), listX + half + 5, y + 3, MUTED, false);
        y += 16;
        if (filtersOpen) y += filters(g, listX, y, listW, query, () -> dirty = true);
        int per = Math.max(4, (listW + 2) / 36), cw = (listW - (per - 1) * 2) / per, ch = cw * 86 / 59, view = height - y - 5;
        listRows = (results.size() + per - 1) / per;
        scrollList = Math.max(0, Math.min(scrollList, listRows - view / (ch + 2)));
        g.enableScissor(listX, y, listX + listW, y + view);
        Map<Integer, Integer> have = new HashMap<>();
        for (List<Integer> l : List.of(deck.main, deck.extra, deck.side)) for (int c : l) have.merge(c, 1, Integer::sum);
        for (int r = 0; r * (ch + 2) < view; r++) for (int k = 0; k < per; k++) {
            int i = (scrollList + r) * per + k;
            if (i >= results.size()) break;
            int code = results.get(i).code, x = listX + k * (cw + 2), cy = y + r * (ch + 2), n = have.getOrDefault(code, 0);
            cell(g, mx, my, x, cy, cw, ch, code, Zone.LIST, y, y + view);
            if (n > 0) { g.fill(x + cw - 9, cy + ch - 10, x + cw, cy + ch, 0xFFE6BD69); g.drawString(font, Integer.toString(n), x + cw - 7, cy + ch - 9, 0xFF101826, false); }
        }
        g.disableScissor();
        if (dragging && pressed != null && pressed.zone() != Zone.LIST) outline(g, listX, y, listW, view, RED);
    }

    private void menu(GuiGraphics g) {
        Object[][] items = {
                {"duelhub.deck.new", (Runnable) () -> { keepWork(); open(new DeckStore.Deck()); unsaved = true; }},
                {"duelhub.deck.copy", (Runnable) () -> { keepWork(); DeckStore.Deck d = deck.copy(); d.id = new DeckStore.Deck().id; d.name = clipName(deck.name + " 2"); open(d); unsaved = true; }},
                {"duelhub.deck.import", (Runnable) () -> importText(minecraft.keyboardHandler.getClipboard(), null)},
                {"duelhub.deck.openFile", (Runnable) this::openFile},
                {"duelhub.deck.export", (Runnable) () -> { minecraft.keyboardHandler.setClipboard(DeckStore.toYdke(deck)); say("duelhub.deck.copied", GLOW); }},
                {"duelhub.deck.sample", (Runnable) this::newSample},
                {"duelhub.deck.delete", (Runnable) () -> { store().remove(deck.id); open(store().all().isEmpty() ? new DeckStore.Deck() : store().all().get(0).copy()); lastDeckId = deck.id; unsaved = false; }}};
        int w = 130, x = midX + midW - w, y = TOP + 21, h = items.length * 17 + 5;
        hits.add(new Hit(0, 0, width, height, () -> menuOpen = false, () -> menuOpen = false, 0));
        g.pose().pushPose(); g.pose().translate(0, 0, 50);
        g.fill(x, y, x + w, y + h, 0xFF0F1A2B);
        outline(g, x, y, w, h, GOLD);
        for (int i = 0; i < items.length; i++) { Runnable r = (Runnable) items[i][1]; button(g, x + 3, y + 3 + i * 17, w - 6, 15, Tr.s((String) items[i][0]), () -> { menuOpen = false; r.run(); }); }
        g.pose().popPose();
    }
    private static String clipName(String s) { return s.length() > 40 ? s.substring(0, 40) : s; }

    // ---------------------------------------------------------------- sample hand

    private void newSample() {
        if (deck.main.size() < 5) { say("duelhub.deck.sampleFew", RED); return; }
        sample = new ArrayList<>(deck.main);
        Collections.shuffle(sample, new java.security.SecureRandom());
        drawn = 5;
        Sfx.play("draw");
    }

    private void sampleHand(GuiGraphics g) {
        int n = drawn, w = Math.min(width - 24, 420), x = (width - w) / 2, gap = 4, cw = Math.min(70, (w - 16 - 4 * gap) / 5), step = n <= 5 ? cw + gap : Math.min(cw + gap, (w - 16 - cw) / (n - 1));
        int ch = cw * 86 / 59, h = ch + 48, y = (height - h) / 2, used = step * (n - 1) + cw;
        hits.add(new Hit(0, 0, width, height, () -> sample = null, () -> {}, 0));
        g.pose().pushPose(); g.pose().translate(0, 0, 60);
        g.fill(0, 0, width, height, 0x90000000);
        g.fill(x, y, x + w, y + h, 0xFF0F1A2B);
        outline(g, x, y, w, h, GOLD);
        hits.add(new Hit(x, y, w, h, () -> {}, () -> {}, 0));
        g.drawString(font, clip(Tr.s("duelhub.deck.sampleNote", n, sample.size() - n), w - 12), x + 8, y + 7, GOLD, false);
        for (int i = 0; i < n; i++) {
            int code = sample.get(i), cx = x + (w - used) / 2 + i * step;
            card(g, code, cx, y + 21, cw, ch);
            hits.add(new Hit(cx, y + 21, i == n - 1 ? cw : step, ch, () -> showPreview(code), null, 0));
        }
        int bw = (w - 24) / 3, by = y + h - 21;
        button(g, x + 8, by, bw, 16, Tr.s("duelhub.deck.sampleNew"), this::newSample);
        button(g, x + 12 + bw, by, bw, 16, Tr.s("duelhub.deck.sampleMore"), () -> { if (drawn < sample.size()) { drawn++; Sfx.play("draw"); } });
        button(g, x + 16 + 2 * bw, by, bw, 16, Tr.s("duelhub.ui.close"), () -> sample = null);
        g.pose().popPose();
    }

    // ---------------------------------------------------------------- import

    private void openFile() {
        Thread t = new Thread(() -> { // the file window blocks until it is closed
            String path = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_openFileDialog("YGOPRO deck (.ydk)", "", null, null, false);
            if (path == null) return;
            try {
                Path f = Path.of(path);
                if (Files.size(f) > 200 * 1024) throw new java.io.IOException("too big");
                String text = Files.readString(f), file = f.getFileName().toString().replaceAll("(?i)\\.(ydk|txt)$", "");
                minecraft.execute(() -> importText(text, clipName(file)));
            } catch (java.io.IOException | RuntimeException e) { minecraft.execute(() -> say("duelhub.deck.importBad", RED)); }
        }, "duelhub-open-deck");
        t.setDaemon(true); t.start();
    }

    private void importText(String text, String fileName) {
        // passcodes this database lacks may be new cards EDOPro has under pre-release codes: ask YGOPRODeck once, then import
        List<Integer> unknown = new ArrayList<>();
        try { for (String u : DeckStore.parse(text, db()).unknown()) if (u.matches("\\d{1,9}")) unknown.add(Integer.parseInt(u)); } catch (RuntimeException ignored) {}
        if (unknown.isEmpty()) { readDeck(text, fileName); return; }
        say("duelhub.deck.lookingUp", MUTED, unknown.size());
        Thread t = new Thread(() -> {
            try { OfficialMap.lookup(ClientData.data().dir(), db(), unknown); }
            catch (Exception e) { DuelHub.LOG.info("card lookup failed: {}", e.toString()); }
            minecraft.execute(() -> readDeck(text, fileName));
        }, "duelhub-card-lookup");
        t.setDaemon(true); t.start();
    }

    private void readDeck(String text, String fileName) {
        try {
            DeckStore.Imported im = DeckStore.parse(text, db());
            im.deck().name = fileName != null ? fileName : deck.main.isEmpty() && deck.extra.isEmpty() ? deck.name : Tr.s("duelhub.deck.imported");
            keepWork();
            open(im.deck()); unsaved = true;
            if (im.unknown().isEmpty()) say("duelhub.deck.importOk", GLOW, im.format(), deck.main.size() + deck.extra.size() + deck.side.size());
            else say("duelhub.deck.importSome", RED, im.unknown().size(), String.join(", ", im.unknown().subList(0, Math.min(3, im.unknown().size()))));
        } catch (RuntimeException e) { say("duelhub.deck.importBad", RED); }
    }

    // ---------------------------------------------------------------- mouse

    private Cell cellAt(double mx, double my) { for (Cell c : cells) if (c.in(mx, my)) return c; return null; }
    private void move(Cell c) { if (c.zone() == Zone.LIST) add(c.code(), hasShiftDown()); else remove(c.code(), c.zone()); }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true; // text boxes, buttons, the menu and the sample hand
        setFocused(null);
        Cell c = cellAt(mx, my);
        if (c == null) return false;
        showPreview(c.code());
        if (button == 1) { move(c); return true; }
        if (button != 0) return false;
        int s = Math.min(12, c.w() / 2 + 1);
        long t = System.currentTimeMillis();
        boolean corner = mx >= c.x() + c.w() - s && my < c.y() + s, twice = c.code() == lastCode && c.zone() == lastZone && t - lastClick < 300;
        if (corner || twice) { move(c); lastClick = 0; return true; }
        lastCode = c.code(); lastZone = c.zone(); lastClick = t;
        pressed = c; pressX = mx; pressY = my;
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (pressed != null && Math.hypot(mx - pressX, my - pressY) > 5) dragging = true;
        return dragging || super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (dragging && pressed != null) {
            boolean overList = mx >= listX, overDeck = mx >= midX && mx < listX;
            if (pressed.zone() == Zone.LIST ? overDeck : overList) move(pressed);
        }
        pressed = null; dragging = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    protected void afterRender(GuiGraphics g, int mx, int my) {
        if (!dragging || pressed == null) return;
        g.pose().pushPose(); g.pose().translate(0, 0, 100);
        card(g, pressed.code(), mx - 18, my - 26, 36, 52);
        outline(g, mx - 18, my - 26, 36, 52, GOLD);
        g.pose().popPose();
    }

    @Override
    protected boolean scroll(double mx, double my, double sy) {
        if (mx >= listX) scrollList = Math.max(0, scrollList - (int) Math.signum(sy)); else scrollDeck -= (int) (sy * 24);
        return true;
    }

    @Override
    public void removed() {
        keepWork(); // tab switch, Esc
        super.removed();
    }

    /** For the test driver: open the sample hand / add cards without a mouse. */
    void drive(String what) { switch (what) { case "sample" -> newSample(); case "menu" -> menuOpen = !menuOpen; case "filters" -> filtersOpen = !filtersOpen; case "pick" -> { if (!results.isEmpty()) { showPreview(results.get(0).code); add(results.get(0).code, false); } } default -> {} } }
}
