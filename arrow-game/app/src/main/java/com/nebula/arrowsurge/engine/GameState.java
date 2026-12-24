package com.nebula.arrowsurge.engine;

/**
 * Explicit turn state machine wrapping a Board (RULES.md §9):
 *
 *   LOADING -> SETTLED -> ANIMATING -> RESOLVING -> SETTLED | WON | DEADLOCK
 *
 * A player tap is only accepted in SETTLED. The engine applies the rotation,
 * then runs the deterministic cascade. Animation is the view's concern; the
 * engine exposes the full ordered event list so the view can stagger 60-90ms.
 */
public final class GameState {

    public enum Phase { LOADING, SETTLED, ANIMATING, RESOLVING, WON, DEADLOCK }

    private Board board;
    private Phase phase = Phase.LOADING;
    private int taps;
    private int lastCascadeDepth;
    private RulesResolver.CascadeResult lastResult;

    /** Result of a tap attempt. */
    public static final class TapOutcome {
        public final boolean accepted;     // rotation happened
        public final boolean blockedFdbk;  // locked/frozen tapped -> shake feedback
        public final boolean invalidCell;  // stone/portal/empty tapped -> soft blip
        public final int cellIndex;
        public final RulesResolver.CascadeResult cascade; // null if nothing launched
        public final Phase phaseAfter;

        TapOutcome(boolean accepted, boolean blockedFdbk, boolean invalidCell,
                   int cellIndex, RulesResolver.CascadeResult cascade, Phase phaseAfter) {
            this.accepted = accepted; this.blockedFdbk = blockedFdbk;
            this.invalidCell = invalidCell; this.cellIndex = cellIndex;
            this.cascade = cascade; this.phaseAfter = phaseAfter;
        }
    }

    public GameState(Board startBoard) {
        if (!startBoard.isStable()) {
            throw new IllegalStateException(
                "SETTLED INVARIANT violated at load: index " + startBoard.firstLaunchableIndex());
        }
        this.board = startBoard;
        this.phase = startBoard.isWon() ? Phase.WON : Phase.SETTLED;
    }

    public Board board() { return board; }
    public Phase phase() { return phase; }
    public int taps() { return taps; }
    public int lastCascadeDepth() { return lastCascadeDepth; }
    public RulesResolver.CascadeResult lastResult() { return lastResult; }

    /** Replace board wholesale (undo / shuffle / resume). Re-validates settledness. */
    public void restore(Board b, int tapsSoFar) {
        if (!b.isStable()) {
            throw new IllegalStateException("restored board must be settled");
        }
        this.board = b;
        this.taps = tapsSoFar;
        this.phase = b.isWon() ? Phase.WON : Phase.SETTLED;
        this.lastResult = null;
        this.lastCascadeDepth = 0;
    }

    /**
     * Player tap on cell index. Returns outcome; engine transitions through
     * RESOLVING synchronously and lands in SETTLED/WON/DEADLOCK. Views animate
     * after the fact using the returned event list.
     */
    public TapOutcome tap(int index) {
        if (phase != Phase.SETTLED) {
            return new TapOutcome(false, false, false, index, null, phase);
        }
        int size = board.size();
        int r = index / size, c = index % size;
        int v = board.get(r, c);
        int k = Board.kind(v);
        if (k == Board.K_LOCKED || k == Board.K_FROZEN) {
            return new TapOutcome(false, true, false, index, null, phase); // shake, no cost
        }
        if (!Board.tappable(v)) {
            return new TapOutcome(false, false, true, index, null, phase); // invalid cell
        }
        phase = Phase.RESOLVING;
        board.rotateCW(r, c);
        taps++;
        RulesResolver.CascadeResult res = RulesResolver.resolve(board);
        lastResult = res;
        lastCascadeDepth = res.depth;
        if (res.won) phase = Phase.WON;
        else if (res.deadlocked) phase = Phase.DEADLOCK;
        else phase = Phase.SETTLED;
        return new TapOutcome(true, false, false, index, res.depth > 0 ? res : null, phase);
    }

    /** Star rating per RULES.md §7. */
    public static int starsFor(int taps, int par) {
        if (taps <= par) return 3;
        int two = (int) Math.ceil(par * 1.25);
        if (taps <= two) return 2;
        return 1;
    }
}
