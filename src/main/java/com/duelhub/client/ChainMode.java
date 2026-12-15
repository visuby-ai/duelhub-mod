package com.duelhub.client;

import com.duelhub.engine.Duel;
import com.duelhub.engine.DuelSession;
import com.duelhub.engine.Msg;
import com.duelhub.engine.Ocg;
import com.duelhub.engine.Session;

/** Which "chain a card?" questions are worth asking (the website's Chain setting). */
final class ChainMode {
    private ChainMode() {}

    /** True when this question can be passed without asking. */
    static boolean passes(Session session, DuelSession.Snapshot s) {
        Msg p = s == null ? null : s.prompt();
        if (p == null || !s.myPrompt() || p.type != Ocg.MSG_SELECT_CHAIN || p.forced || s.retry() || p.selects.isEmpty()) return false;
        return switch (ClientSettings.get().chain) {
            case ALWAYS -> false;
            case OFF -> true;
            case AUTO -> s.chain().isEmpty() && lastByOpponent(session, s) == null;
        };
    }

    /** What the opponent did since the last answer (the newest), or null. */
    static Duel.Event lastByOpponent(Session session, DuelSession.Snapshot s) {
        for (int i = s.feed().size() - 1; i >= 0; i--) {
            Duel.Event e = s.feed().get(i);
            if (e.n() <= session.answeredAt()) return null;
            if (e.seat() == 1 && (e.kind().equals("summon") || e.kind().equals("activate") || e.kind().equals("attack"))) return e;
        }
        return null;
    }
}
