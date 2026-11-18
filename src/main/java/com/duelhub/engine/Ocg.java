package com.duelhub.engine;

/** Engine constants (ocgapi_constants.h). */
public final class Ocg {
    private Ocg() {}

    public static final int VERSION_MAJOR = 11;

    // locations
    public static final int DECK = 0x01, HAND = 0x02, MZONE = 0x04, SZONE = 0x08, GRAVE = 0x10, REMOVED = 0x20, EXTRA = 0x40, OVERLAY = 0x80;
    // positions
    public static final int FACEUP_ATTACK = 0x1, FACEDOWN_ATTACK = 0x2, FACEUP_DEFENSE = 0x4, FACEDOWN_DEFENSE = 0x8,
            FACEDOWN = FACEDOWN_ATTACK | FACEDOWN_DEFENSE, DEFENSE = FACEUP_DEFENSE | FACEDOWN_DEFENSE;
    // card types
    public static final int TYPE_MONSTER = 0x1, TYPE_SPELL = 0x2, TYPE_TRAP = 0x4, TYPE_FUSION = 0x40, TYPE_SYNCHRO = 0x2000,
            TYPE_TOKEN = 0x4000, TYPE_XYZ = 0x800000, TYPE_PENDULUM = 0x1000000, TYPE_LINK = 0x4000000;
    // query flags
    public static final int Q_CODE = 0x1, Q_POSITION = 0x2, Q_ALIAS = 0x4, Q_TYPE = 0x8, Q_LEVEL = 0x10, Q_RANK = 0x20, Q_ATTRIBUTE = 0x40,
            Q_RACE = 0x80, Q_ATTACK = 0x100, Q_DEFENSE = 0x200, Q_BASE_ATTACK = 0x400, Q_BASE_DEFENSE = 0x800, Q_OVERLAY_CARD = 0x10000,
            Q_COUNTERS = 0x20000, Q_LINK = 0x800000, Q_END = 0x80000000;
    // process results
    public static final int STATUS_END = 0, STATUS_AWAITING = 1, STATUS_CONTINUE = 2;
    // hints
    public static final int HINT_SELECTMSG = 3, HINT_EFFECT = 5, HINT_CARD = 10;
    // Master Rule 5
    public static final long MODE_MR5 = 0x800 | 0x2000 | 0x4000 | 0x8000 | 0x20000;

    // messages
    public static final int MSG_RETRY = 1, MSG_HINT = 2, MSG_WIN = 5,
            MSG_SELECT_BATTLECMD = 10, MSG_SELECT_IDLECMD = 11, MSG_SELECT_EFFECTYN = 12, MSG_SELECT_YESNO = 13, MSG_SELECT_OPTION = 14,
            MSG_SELECT_CARD = 15, MSG_SELECT_CHAIN = 16, MSG_SELECT_PLACE = 18, MSG_SELECT_POSITION = 19, MSG_SELECT_TRIBUTE = 20,
            MSG_SORT_CHAIN = 21, MSG_SELECT_COUNTER = 22, MSG_SELECT_SUM = 23, MSG_SELECT_DISFIELD = 24, MSG_SORT_CARD = 25,
            MSG_SELECT_UNSELECT_CARD = 26, MSG_CONFIRM_CARDS = 31, MSG_SHUFFLE_HAND = 33, MSG_NEW_TURN = 40, MSG_NEW_PHASE = 41,
            MSG_MOVE = 50, MSG_POS_CHANGE = 53, MSG_SET = 54, MSG_SUMMONING = 60, MSG_SPSUMMONING = 62, MSG_FLIPSUMMONING = 64,
            MSG_CHAINING = 70, MSG_CHAIN_SOLVING = 72, MSG_CHAIN_SOLVED = 73, MSG_CHAIN_END = 74, MSG_CHAIN_NEGATED = 75, MSG_CHAIN_DISABLED = 76,
            MSG_BECOME_TARGET = 83, MSG_DRAW = 90, MSG_DAMAGE = 91, MSG_RECOVER = 92, MSG_LPUPDATE = 94, MSG_PAY_LPCOST = 100,
            MSG_ATTACK = 110, MSG_TOSS_COIN = 130, MSG_TOSS_DICE = 131, MSG_ROCK_PAPER_SCISSORS = 132,
            MSG_ANNOUNCE_RACE = 140, MSG_ANNOUNCE_ATTRIB = 141, MSG_ANNOUNCE_CARD = 142, MSG_ANNOUNCE_NUMBER = 143;

    // responses
    public static final int R_SELECT_BATTLECMD = 0, R_SELECT_IDLECMD = 1, R_SELECT_EFFECTYN = 2, R_SELECT_YESNO = 3, R_SELECT_OPTION = 4,
            R_SELECT_CARD = 5, R_SELECT_UNSELECT_CARD = 7, R_SELECT_CHAIN = 8, R_SELECT_DISFIELD = 9, R_SELECT_PLACE = 10,
            R_SELECT_POSITION = 11, R_SELECT_TRIBUTE = 12, R_SELECT_COUNTER = 13, R_SELECT_SUM = 14, R_SORT_CARD = 15,
            R_ANNOUNCE_RACE = 16, R_ANNOUNCE_ATTRIB = 17, R_ANNOUNCE_CARD = 18, R_ANNOUNCE_NUMBER = 19, R_ROCK_PAPER_SCISSORS = 20;

    // idle / battle command actions
    public static final int IDLE_SUMMON = 0, IDLE_SPSUMMON = 1, IDLE_POSCHANGE = 2, IDLE_MSET = 3, IDLE_SSET = 4, IDLE_ACTIVATE = 5, IDLE_TO_BP = 6, IDLE_TO_EP = 7;
    public static final int BATTLE_CHAIN = 0, BATTLE_ATTACK = 1, BATTLE_TO_M2 = 2, BATTLE_TO_EP = 3;

    public static boolean isPrompt(int msg) {
        return (msg >= 10 && msg <= 26) || (msg >= 140 && msg <= 143) || msg == MSG_ROCK_PAPER_SCISSORS;
    }
}
