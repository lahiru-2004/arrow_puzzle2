package com.nebula.arrowsurge.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic cascade resolution per RULES.md §4:
 *
 *   after any change, scan row-major, launch the first launchable arrow,
 *   re-scan from the start, repeat until stable.
 *
 * Side effects during a cascade:
 *   - Z3 locks: every launch decrements all locked arrows' remaining counter
 *     (a locked arrow unlocks when its counter reaches 0). The launching arrow
 *     itself never counts toward its own lock.
 *   - Z4 frozen: an arrow orthogonally adjacent to the cell that just launched
 *     thaws immediately (before the next re-scan), so it may chain-launch.
 *
 * Pure Java — no android.* imports.
 */
public final class RulesResolver {

    /** One launch event inside a cascade. */
    public static final class Launch {
        public final int index;      // row-major cell index of the launcher
        public final int row, col;
        public final int dir;        // direction it flew off in
        public final int step;       // 1-based position within the cascade
        public final List<Integer> thawed = new ArrayList<>();   // indices thawed by this launch
        public final List<Integer> unlocked = new ArrayList<>(); // indices unlocked by this launch
        public final int portalPairUsed; // -1 if the ray did not pass a portal

        Launch(int index, int row, int col, int dir, int step, int portalPairUsed) {
            this.index = index; this.row = row; this.col = col;
            this.dir = dir; this.step = step; this.portalPairUsed = portalPairUsed;
        }
    }

    /** Result of resolving one settled turn. */
    public static final class CascadeResult {
        public final List<Launch> launches;
        public final int depth;      // number of launches
        public final boolean won;
        public final boolean deadlocked; // stable, non-empty, and no single tap helps

        CascadeResult(List<Launch> launches, int depth, boolean won, boolean deadlocked) {
            this.launches = launches; this.depth = depth; this.won = won;
            this.deadlocked = deadlocked;
        }
    }

    private RulesResolver() {}

    /**
     * Resolve the cascade on {@code board} IN PLACE until stable or won.
     * Returns the ordered launch events (empty list if already stable).
     */
    public static CascadeResult resolve(Board board) {
        List<Launch> launches = new ArrayList<>();
        int step = 0;
        while (true) {
            int i = board.firstLaunchableIndex();
            if (i < 0) break;
            int r = i / board.size(), c = i % board.size();
            int v = board.get(r, c);
            int dir = Board.dirOf(v);
            int pid = firstPortalOnRay(board, r, c, dir);
            step++;
            Launch l = new Launch(i, r, c, dir, step, pid);

            // Z4: frozen arrows orthogonally ADJACENT to the launching arrow thaw.
            for (int d = 0; d < 4; d++) {
                int nr = r + Dir.DR[d], nc = c + Dir.DC[d];
                if (board.inBounds(nr, nc) && Board.kind(board.get(nr, nc)) == Board.K_FROZEN) {
                    board.thaw(nr, nc);
                    l.thawed.add(board.idx(nr, nc));
                }
            }
            // Z3: every OTHER locked arrow's remaining counter decrements; at 0 it unlocks.
            for (int j = 0; j < board.raw().length; j++) {
                int cv = board.raw()[j];
                if (Board.kind(cv) == Board.K_LOCKED && j != i) {
                    int nv = Board.unlockStep(cv);
                    board.raw()[j] = nv;
                    if (Board.kind(nv) == Board.K_ARROW) l.unlocked.add(j);
                }
            }
            // The launcher leaves the board.
            board.set(r, c, Board.EMPTY);

            launches.add(l);
            if (board.isWon()) break;
        }
        boolean won = board.isWon();
        boolean dead = !won && board.isStable() && isDeadlock(board);
        return new CascadeResult(launches, step, won, dead);
    }

    /** Row-major id of the first portal pad hit by the launch ray, else -1. */
    public static int firstPortalOnRay(Board board, int r0, int c0, int dir) {
        int r = r0, c = c0;
        while (true) {
            r += Dir.DR[dir];
            c += Dir.DC[dir];
            if (!board.inBounds(r, c)) return -1;
            int v = board.get(r, c);
            if (v == Board.EMPTY) continue;
            if (Board.kind(v) == Board.K_PORTAL) return Board.portalId(v);
            return -1;
        }
    }

    /**
     * Deadlock detection API (RULES.md §8): board is stable & non-empty and NO
     * sequence of rotations can ever make progress. Cheap sound test used at
     * runtime: for every tappable arrow and every reachable rotation of it, the
     * rotated arrow must not be launchable AND removing-blocking analysis must
     * show nothing can become launchable. We use the exact iterative form:
     * simulate all single taps; if none produces a launch and no unlock/thaw
     * trigger exists (board has no pending triggers), the state is deadlocked.
     * Full proof-of-unsolvability lives in Solver.exhaustiveSolvable().
     */
    public static boolean isDeadlock(Board board) {
        if (!board.isStable() || board.isWon()) return false;
        // Any launchable-after-one-rotation arrow means NOT deadlocked.
        for (int i = 0; i < board.raw().length; i++) {
            int v = board.raw()[i];
            if (!Board.tappable(v)) continue;
            int r = i / board.size(), c = i % board.size();
            for (int rot = 1; rot <= 3; rot++) {
                board.set(r, c, Board.makeArrow((Board.dirOf(v) + rot) & 3));
                boolean ok = board.canLaunch(r, c);
                board.set(r, c, v);
                if (ok) return false;
            }
        }
        // Locked arrows present => future launches could unlock them? No: with no
        // launch possible now, nothing can ever decrement counters. Frozen arrows
        // need an adjacent launch; none can happen. So deadlock stands.
        return true;
    }

    /** Convenience: does resolving produce at least one launch? Non-mutating. */
    public static boolean wouldLaunch(Board board) {
        return board.firstLaunchableIndex() >= 0;
    }

    /** Validate the SETTLED INVARIANT: returns offending index or -1. */
    public static int assertSettled(Board board) {
        return board.firstLaunchableIndex();
    }
}
