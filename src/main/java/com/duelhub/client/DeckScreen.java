package com.duelhub.client;

import com.duelhub.data.CardDb;
import com.duelhub.data.CardSearch;
import com.duelhub.data.DeckStore;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Build and keep decks: your deck on the left, card search on the right; import / export deck codes. */
public class DeckScreen extends HubScreen {
    private static String lastDeckId;
    private DeckStore.Deck deck;
    private boolean unsaved;
    private EditBox name, search;
    private List<Integer> results = List.of();
    private int scrollDeck, scrollResults, rowsDeck, rowsResults;
    private boolean dirty = true;
    private long typedAt;
    private String message = "";
    private int messageColor = MUTED;

    public DeckScreen() { super(Tab.DECKS); }

    private DeckStore store() { return ClientData.decks(); }

    @Override
    protected void init() {
        if (deck == null) {
            DeckStore.Deck d = lastDeckId == null ? null : store().get(lastDeckId);
            if (d == null && !store().all().isEmpty()) d = store().all().get(0);
            deck = d == null ? new DeckStore.Deck() : d.copy();
        }
        int pw = Math.max(90, width / 6), mid = pw + 8, half = (width - mid) / 2;
        name = addRenderableWidget(new EditBox(font, mid + 14, TOP + 3, Math.max(40, half - 34), 16, Component.translatable("duelhub.deck.name")));
        name.setValue(deck.name);
        name.setMaxLength(40);
        name.setResponder(s -> { if (!s.equals(deck.name)) { deck.name = s; unsaved = true; } });
        int sx = mid + half + 6;
        search = addRenderableWidget(new EditBox(font, sx, TOP + 3, Math.max(40, width - sx - 6), 16, Component.translatable("duelhub.db.search")));
        search.setHint(Component.translatable("duelhub.db.search"));
        search.setValue(DatabaseScreen.lastQuery);
        search.setResponder(s -> { DatabaseScreen.lastQuery = s; typedAt = System.currentTimeMillis(); dirty = true; });
    }

    private void refresh() {
        CardSearch s = ClientData.search();
        if (s == null) return;
        List<Integer> codes = new ArrayList<>();
        for (CardDb.Card c : s.find(DatabaseScreen.lastQuery, DatabaseScreen.lastKind, DatabaseScreen.lastAttr, DatabaseScreen.lastSort)) codes.add(c.code);
        results = codes; scrollResults = 0; dirty = false;
    }

    private void say(String key, int color, Object... args) { message = Component.translatable(key, args).getString(); messageColor = color; }

    private void switchDeck(int step) {
        List<DeckStore.Deck> all = store().all();
        if (all.isEmpty()) return;
        int i = 0;
        for (int k = 0; k < all.size(); k++) if (all.get(k).id.equals(deck.id)) i = k;
        deck = all.get(Math.floorMod(i + step, all.size())).copy();
        lastDeckId = deck.id; unsaved = false; name.setValue(deck.name); scrollDeck = 0; message = "";
    }

    private void add(int code, boolean side) {
        CardDb.Card c = db().get(code);
        if (c == null) return;
        String why = DeckStore.canAdd(deck, c, db());
        if (why != null) { say(why, RED); return; }
        if (side) { if (deck.side.size() >= 15) { say("duelhub.deck.full", RED); return; } deck.side.add(code); }
        else if (c.isExtra()) deck.extra.add(code); else deck.main.add(code);
        unsaved = true; message = "";
    }

    private List<Integer> sorted(List<Integer> l) {
        List<Integer> s = new ArrayList<>(l);
        s.sort(Comparator.comparingInt((Integer c) -> { CardDb.Card x = db().get(c); return x == null ? 9 : x.isMonster() ? 0 : (x.type & 2) != 0 ? 1 : 2; }).thenComparing(c -> db().name(c)));
        return s;
    }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        if (dirty && System.currentTimeMillis() - typedAt > 150) refresh();
        int pw = Math.max(90, width / 6), mid = pw + 8, half = (width - mid) / 2;
        preview(g, 4, TOP + 4, pw, height - TOP - 8);
        // ---- deck side
        button(g, mid, TOP + 4, 12, 16, "<", () -> switchDeck(-1));
        button(g, mid + half - 18, TOP + 3, 12, 16, ">", () -> switchDeck(1));
        int bx = mid, by = TOP + 23, bw = (half - 16) / 5;
        button(g, bx, by, bw, 14, Component.translatable("duelhub.deck.new").getString(), () -> { deck = new DeckStore.Deck(); name.setValue(deck.name); unsaved = true; });
        button(g, bx + bw + 2, by, bw, 14, Component.translatable("duelhub.deck.save").getString(), () -> { store().put(deck); lastDeckId = deck.id; unsaved = false; say("duelhub.deck.saved", GLOW); });
        button(g, bx + 2 * (bw + 2), by, bw, 14, Component.translatable("duelhub.deck.import").getString(), this::importClipboard);
        button(g, bx + 3 * (bw + 2), by, bw, 14, Component.translatable("duelhub.deck.export").getString(), () -> { minecraft.keyboardHandler.setClipboard(DeckStore.toYdke(deck)); say("duelhub.deck.copied", GLOW); });
        button(g, bx + 4 * (bw + 2), by, bw, 14, Component.translatable("duelhub.deck.delete").getString(), () -> { store().remove(deck.id); deck = store().all().isEmpty() ? new DeckStore.Deck() : store().all().get(0).copy(); name.setValue(deck.name); unsaved = false; });
        List<String[]> problems = DeckStore.problems(deck, db());
        String status = problems.isEmpty() ? Component.translatable("duelhub.deck.ok").getString() : Component.translatable(problems.get(0)[0], (Object[]) java.util.Arrays.copyOfRange(problems.get(0), 1, problems.get(0).length)).getString();
        g.drawString(font, clip((unsaved ? "* " : "") + status, half - 4), mid, by + 18, problems.isEmpty() ? GLOW : RED, false);
        if (!message.isEmpty()) g.drawString(font, clip(message, half - 4), mid, by + 29, messageColor, false);
        // the deck: Main, Extra, Side in one scrolling list with headings
        int dy = by + 52, dh = height - dy - 6;
        List<Integer> list = new ArrayList<>();
        List<Integer> main = sorted(deck.main), extra = sorted(deck.extra), side = sorted(deck.side);
        list.addAll(main); list.addAll(extra); list.addAll(side);
        int[] mark = new int[list.size()];
        for (int i = main.size(); i < main.size() + extra.size(); i++) mark[i] = 0xFF8A7BD3;
        for (int i = main.size() + extra.size(); i < list.size(); i++) mark[i] = 0xFF46607F;
        g.drawString(font, clip(Component.translatable("duelhub.deck.counts", deck.main.size(), deck.extra.size(), deck.side.size()).getString(), half - 6), mid, dy - 10, MUTED, false);
        rowsDeck = grid(g, list, mid, dy, half - 6, dh, 26, scrollDeck, i -> {
            int code = list.get(i);
            if (i < main.size()) deck.main.remove((Integer) code); else if (i < main.size() + extra.size()) deck.extra.remove((Integer) code); else deck.side.remove((Integer) code);
            unsaved = true;
        }, null, mark);
        // ---- search side
        int sx = mid + half + 6, sw = width - sx - 6;
        String kind = Component.translatable("duelhub.db.kind." + DatabaseScreen.lastKind.name().toLowerCase()).getString();
        button(g, sx, TOP + 23, Math.min(90, sw), 14, kind, () -> { DatabaseScreen.lastKind = CardSearch.Kind.values()[(DatabaseScreen.lastKind.ordinal() + 1) % 5]; dirty = true; });
        g.drawString(font, clip(Component.translatable("duelhub.deck.addHint").getString(), sw), sx, TOP + 40, MUTED, false);
        rowsResults = grid(g, results, sx, TOP + 52, sw, height - TOP - 58, 30, scrollResults, i -> add(results.get(i), hasShiftDown()), i -> add(results.get(i), true), null);
    }

    private void importClipboard() {
        String text = minecraft.keyboardHandler.getClipboard();
        // passcodes this database lacks may be new cards EDOPro has under pre-release codes: ask YGOPRODeck once, then import
        java.util.List<Integer> unknown = new java.util.ArrayList<>();
        try { for (String u : DeckStore.parse(text, db()).unknown()) if (u.matches("\\d{1,10}")) unknown.add(Integer.parseInt(u)); } catch (RuntimeException ignored) {}
        if (!unknown.isEmpty()) {
            say("duelhub.deck.lookingUp", MUTED, unknown.size());
            Thread t = new Thread(() -> {
                try { com.duelhub.data.OfficialMap.lookup(ClientData.data().dir(), db(), unknown); }
                catch (Exception e) { com.duelhub.DuelHub.LOG.info("card lookup failed: {}", e.toString()); }
                minecraft.execute(() -> importText(text));
            }, "duelhub-card-lookup");
            t.setDaemon(true); t.start();
            return;
        }
        importText(text);
    }

    private void importText(String text) {
        try {
            DeckStore.Imported im = DeckStore.parse(text, db());
            im.deck().name = deck.main.isEmpty() && deck.extra.isEmpty() ? deck.name : Component.translatable("duelhub.deck.imported").getString();
            deck = im.deck(); name.setValue(deck.name); unsaved = true;
            if (im.unknown().isEmpty()) say("duelhub.deck.importOk", GLOW, im.format(), deck.main.size() + deck.extra.size() + deck.side.size());
            else say("duelhub.deck.importSome", RED, im.unknown().size(), String.join(", ", im.unknown().subList(0, Math.min(3, im.unknown().size()))));
        } catch (RuntimeException e) { say("duelhub.deck.importBad", RED); }
    }

    @Override
    protected boolean scroll(double mx, double my, double sy) {
        int pw = Math.max(90, width / 6), mid = pw + 8, half = (width - mid) / 2;
        if (mx < mid + half) scrollDeck = Math.max(0, Math.min(Math.max(0, rowsDeck - 1), scrollDeck - (int) Math.signum(sy)));
        else scrollResults = Math.max(0, Math.min(Math.max(0, rowsResults - 1), scrollResults - (int) Math.signum(sy)));
        return true;
    }

    @Override
    public void removed() {
        if (unsaved && !deck.main.isEmpty()) { store().put(deck); lastDeckId = deck.id; } // keep work in progress (tab switch, Esc)
        super.removed();
    }
}
