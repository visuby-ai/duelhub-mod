package com.duelhub.engine;

/** What the duel screen talks to: a duel on this computer, a replay, or a duel on the server. */
public interface Session extends AutoCloseable {
    DuelSession.Snapshot snapshot();
    /** True while the engine is working (the screen ignores clicks meanwhile). */
    boolean busy();
    /** The finished duel as a replay file (null while it runs, or when this side has none). */
    ReplayData finished();
    void answer(Resp r);
    /** Zone answers with view seats (0 = you). */
    void answerPlaces(int type, int[][] seatZones);
    /** Let the AI answer the current question for you. */
    void auto();
    void undo();
    default void replayGoTo(int k) {}
    default void replaySwapSide() {}
    /** The newest event (Duel.Event.n) the table showed when the last question was answered. */
    default int answeredAt() { return 0; }
    /** Online duels: give up. */
    default void concede() {}
    @Override void close();
}
