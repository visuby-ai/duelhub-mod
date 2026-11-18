package com.duelhub.engine;

/** A finished duel as a file: seed, cards in their original order and every answer (Base64). Saved as JSON (Gson). */
public final class ReplayData {
    public int v = 1;
    public long[] seed;
    public int firstPlayer;
    public String[] names;
    public int[][] cards;
    public String[] wires;
    public int winner, turns;
    public long at;
    /** For the history list. */
    public String opponent, myDeck, level;
    public int mySeat;
}
