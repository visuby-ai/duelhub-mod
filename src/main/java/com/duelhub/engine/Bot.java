package com.duelhub.engine;

import com.duelhub.data.CardDb;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** The computer opponent (port of the website's botResponse): easy, normal or hard. */
final class Bot {
    private final CardDb db;
    private final String level;
    private final boolean smart;
    private final Random rand = new Random();
    private Msg lastPrompt;
    private Resp lastResp;
    private Set<String> refused = new HashSet<>();
    private int actionsThisTurn, attackerAtk;

    Bot(CardDb db, String level) {
        this.db = db;
        this.level = level == null ? "normal" : level;
        this.smart = !this.level.equals("easy");
    }

    void newTurn() { actionsThisTurn = 0; }

    private int atk(int code) { CardDb.Card c = db.get(code); return c == null ? 0 : c.atk; }
    private int def(int code) { CardDb.Card c = db.get(code); return c == null ? 0 : c.def; }

    /** The first answer the engine has not refused yet (it asks again after a refusal). */
    private Resp first(List<Resp> options) {
        for (Resp r : options) if (!refused.contains(r.key)) return r;
        return options.get(options.size() - 1);
    }

    Resp answer(Msg m, boolean retried, Duel duel, int seat) {
        if (m != lastPrompt) { lastPrompt = m; refused = new HashSet<>(); }
        else if (retried && lastResp != null) refused.add(lastResp.key);
        Resp r = pick(m, duel, seat);
        lastResp = r;
        return r;
    }

    private List<Integer> byAtk(List<Msg.CardRef> list) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) idx.add(i);
        idx.sort(Comparator.comparingInt((Integer i) -> atk(list.get(i).code)).reversed());
        return idx;
    }

    private Resp pick(Msg m, Duel duel, int seat) {
        switch (m.type) {
            case Ocg.MSG_SELECT_IDLECMD -> {
                List<Resp> opts = new ArrayList<>();
                if (actionsThisTurn < (smart ? 20 : 15)) {
                    for (int i = 0; i < m.activates.size(); i++) opts.add(Resp.idle(Ocg.IDLE_ACTIVATE, i));
                    for (int i : smart ? byAtk(m.specialSummons) : range(m.specialSummons.size())) opts.add(Resp.idle(Ocg.IDLE_SPSUMMON, i));
                    for (int i : smart ? byAtk(m.summons) : range(m.summons.size())) opts.add(Resp.idle(Ocg.IDLE_SUMMON, i));
                    if (smart) {
                        for (int i = 0; i < m.spellSets.size(); i++) opts.add(Resp.idle(Ocg.IDLE_SSET, i));
                        if (m.summons.isEmpty()) { List<Integer> o = byAtk(m.monsterSets); java.util.Collections.reverse(o); for (int i : o) opts.add(Resp.idle(Ocg.IDLE_MSET, i)); }
                    } else {
                        for (int i = 0; i < m.monsterSets.size(); i++) opts.add(Resp.idle(Ocg.IDLE_MSET, i));
                        for (int i = 0; i < m.spellSets.size(); i++) opts.add(Resp.idle(Ocg.IDLE_SSET, i));
                    }
                }
                if (m.toBp) opts.add(Resp.idle(Ocg.IDLE_TO_BP, 0));
                opts.add(Resp.idle(Ocg.IDLE_TO_EP, 0));
                Resp r = first(opts);
                int action = r.bytes[0];
                if (action < Ocg.IDLE_TO_BP) actionsThisTurn++;
                return r;
            }
            case Ocg.MSG_SELECT_BATTLECMD -> {
                List<Integer> attacks = range(m.attacks.size());
                if (smart) {
                    List<Duel.CardState> opp = duel.query(1 - seat, Ocg.MZONE).stream().filter(c -> c != null).toList();
                    attacks = new ArrayList<>(attacks.stream().filter(i -> {
                        Msg.CardRef c = m.attacks.get(i); int a = atk(c.code);
                        return c.canDirect || opp.isEmpty() || opp.stream().anyMatch(t -> beats(a, t));
                    }).toList());
                    attacks.sort(Comparator.comparingInt((Integer i) -> atk(m.attacks.get(i).code)).reversed());
                }
                List<Resp> opts = new ArrayList<>();
                for (int i : attacks) opts.add(Resp.battle(Ocg.BATTLE_ATTACK, i));
                opts.add(Resp.battle(m.toEp ? Ocg.BATTLE_TO_EP : Ocg.BATTLE_TO_M2, 0));
                opts.add(Resp.battle(Ocg.BATTLE_TO_M2, 0));
                Resp r = first(opts);
                if (r.bytes[0] == Ocg.BATTLE_ATTACK) attackerAtk = atk(m.attacks.get(r.bytes[2] & 0xff | (r.bytes[3] & 0xff) << 8).code);
                return r;
            }
            case Ocg.MSG_SELECT_CHAIN -> {
                boolean theirMove = !duel.chain.isEmpty() && duel.chain.get(duel.chain.size() - 1)[1] != seat;
                boolean battle = duel.phase >= 0x8 && duel.phase <= 0x80;
                boolean want = m.forced || (level.equals("hard") && (theirMove || battle)) || (level.equals("normal") && theirMove && rand.nextDouble() < 0.6);
                List<Resp> opts = new ArrayList<>();
                if (!want) opts.add(Resp.chain(-1));
                for (int i = 0; i < m.selects.size(); i++) opts.add(Resp.chain(i));
                opts.add(Resp.chain(-1));
                return first(opts);
            }
            case Ocg.MSG_SELECT_EFFECTYN -> { return first(List.of(Resp.yesNo(Ocg.R_SELECT_EFFECTYN, true), Resp.yesNo(Ocg.R_SELECT_EFFECTYN, false))); }
            case Ocg.MSG_SELECT_YESNO -> { return first(List.of(Resp.yesNo(Ocg.R_SELECT_YESNO, true), Resp.yesNo(Ocg.R_SELECT_YESNO, false))); }
            case Ocg.MSG_SELECT_OPTION -> { List<Resp> o = new ArrayList<>(); for (int i = 0; i < m.options.length; i++) o.add(Resp.option(i)); return first(o); }
            case Ocg.MSG_SELECT_CARD -> {
                if (smart && m.min <= 1) {
                    List<Integer> order = null, all = range(m.selects.size());
                    int hint = duel.selectHint;
                    Comparator<Integer> mineFirst = Comparator.comparingInt(i -> m.selects.get(i).controller == m.player ? 0 : 1);
                    if (hint == 549) { // attack target: the strongest this attacker beats, else the weakest
                        int a = attackerAtk;
                        order = new ArrayList<>(all);
                        order.sort(Comparator.comparingInt((Integer i) -> { int x = atk(m.selects.get(i).code); return x < a ? 10000 + x : -x; }).reversed());
                    } else if (level.equals("hard") && List.of(502, 503, 505, 507, 520, 551).contains(hint)) { // removal / target: their best
                        order = new ArrayList<>(all);
                        order.sort(mineFirst.reversed().thenComparing(Comparator.comparingInt((Integer i) -> atk(m.selects.get(i).code)).reversed()));
                    } else if (List.of(500, 501, 504, 531).contains(hint)) { // tribute / discard / cost: our weakest
                        order = new ArrayList<>(all);
                        order.sort(mineFirst.thenComparingInt(i -> atk(m.selects.get(i).code)));
                    }
                    if (order != null) { List<Resp> o = new ArrayList<>(); for (int i : order) o.add(Resp.cards(Ocg.R_SELECT_CARD, new int[]{i})); return first(o); }
                }
                List<Resp> o = new ArrayList<>();
                o.add(Resp.cards(Ocg.R_SELECT_CARD, firstN(m.selects.size(), m.min)));
                for (int i = 0; i < m.selects.size(); i++) o.add(Resp.cards(Ocg.R_SELECT_CARD, rotate(m.selects.size(), i, Math.max(1, m.min))));
                return first(o);
            }
            case Ocg.MSG_SELECT_TRIBUTE -> { return first(List.of(Resp.cards(Ocg.R_SELECT_TRIBUTE, firstN(m.selects.size(), m.min)))); }
            case Ocg.MSG_SELECT_UNSELECT_CARD -> {
                List<Resp> o = new ArrayList<>();
                if (m.canFinish) o.add(Resp.unselect(-1));
                for (int i = 0; i < m.selects.size(); i++) o.add(Resp.unselect(i));
                if (o.isEmpty()) o.add(Resp.unselect(-1));
                return first(o);
            }
            case Ocg.MSG_SELECT_PLACE, Ocg.MSG_SELECT_DISFIELD -> {
                List<int[]> places = new ArrayList<>();
                int[][] sides = {{m.player, 0}, {1 - m.player, 16}};
                for (int[] s : sides) {
                    for (int z = 0; z < 7; z++) if ((m.fieldMask & (1 << (s[1] + z))) == 0) places.add(new int[]{s[0], Ocg.MZONE, z});
                    for (int z = 0; z < 8; z++) if ((m.fieldMask & (1 << (s[1] + 8 + z))) == 0) places.add(new int[]{s[0], Ocg.SZONE, z});
                }
                // answers here are already in the core's numbering (m.player is a team)
                return Resp.places(m.type == Ocg.MSG_SELECT_PLACE ? Ocg.R_SELECT_PLACE : Ocg.R_SELECT_DISFIELD, places.subList(0, Math.min(Math.max(1, m.count), places.size())).toArray(new int[0][]));
            }
            case Ocg.MSG_SELECT_POSITION -> {
                boolean weak = smart && atk(m.code) < 1500 && def(m.code) > atk(m.code);
                List<Resp> o = new ArrayList<>();
                for (int p : weak ? new int[]{4, 8, 1, 2} : new int[]{1, 4, 2, 8}) if ((m.positions & p) != 0) o.add(Resp.position(p));
                return first(o);
            }
            case Ocg.MSG_SELECT_SUM -> { return Resp.cards(Ocg.R_SELECT_SUM, sumPick(m)); }
            case Ocg.MSG_SELECT_COUNTER -> {
                int left = m.count; int[] c = new int[m.selects.size()];
                for (int i = 0; i < c.length; i++) { int t = Math.min(left, m.selects.get(i).count); c[i] = t; left -= t; }
                return Resp.counters(c);
            }
            case Ocg.MSG_SORT_CARD, Ocg.MSG_SORT_CHAIN -> { return Resp.sort(null); }
            case Ocg.MSG_ANNOUNCE_RACE -> { return Resp.race(1); }
            case Ocg.MSG_ANNOUNCE_ATTRIB -> { return Resp.attribute(1); }
            case Ocg.MSG_ANNOUNCE_CARD -> { return Resp.announceCard(46986414); }
            case Ocg.MSG_ANNOUNCE_NUMBER -> { return Resp.number(0); }
            case Ocg.MSG_ROCK_PAPER_SCISSORS -> { return Resp.rps(1 + rand.nextInt(3)); }
            default -> { return Resp.chain(-1); }
        }
    }

    private boolean beats(int a, Duel.CardState t) {
        if (t.faceDown()) return level.equals("hard") ? a >= 1500 : a >= 1900;
        return (t.position & Ocg.FACEUP_ATTACK) != 0 ? a > t.attack : a > t.defense;
    }

    private static List<Integer> range(int n) { List<Integer> l = new ArrayList<>(); for (int i = 0; i < n; i++) l.add(i); return l; }
    private static int[] firstN(int n, int k) { int[] r = new int[Math.min(n, k)]; for (int i = 0; i < r.length; i++) r[i] = i; return r; }
    private static int[] rotate(int n, int first, int k) {
        List<Integer> l = new ArrayList<>(); l.add(first); for (int j = 0; j < n; j++) if (j != first) l.add(j);
        return l.subList(0, Math.min(k, l.size())).stream().mapToInt(Integer::intValue).toArray();
    }

    private static int[] sumPick(Msg m) {
        int lo = m.amount & 0xffff, hi = m.amount >>> 16;
        int must = 0; for (Msg.CardRef c : m.selectsMust) must += c.amount & 0xffff;
        List<int[]> items = new ArrayList<>(); // [index, value1, value2]
        for (int i = 0; i < m.selects.size(); i++) { int a = m.selects.get(i).amount; items.add(new int[]{i, a & 0xffff, a >>> 16}); }
        int[] res = dfs(items, 0, must, new ArrayList<>(), m, lo, hi);
        return res != null ? res : firstN(items.size(), m.min);
    }
    private static int[] dfs(List<int[]> items, int k, int sum, List<Integer> chosen, Msg m, int lo, int hi) {
        boolean ok = m.selectMax != 0 ? sum >= lo : (sum == lo || (hi != 0 && sum == hi));
        if (chosen.size() >= m.min && ok) return chosen.stream().mapToInt(Integer::intValue).toArray();
        if (k >= items.size() || chosen.size() >= m.max) return null;
        int[] it = items.get(k);
        for (int v : new int[]{it[1], it[2]}) {
            if (v == 0) continue;
            chosen.add(it[0]);
            int[] r = dfs(items, k + 1, sum + v, chosen, m, lo, hi);
            chosen.remove(chosen.size() - 1);
            if (r != null) return r;
        }
        return dfs(items, k + 1, sum, chosen, m, lo, hi);
    }
}
