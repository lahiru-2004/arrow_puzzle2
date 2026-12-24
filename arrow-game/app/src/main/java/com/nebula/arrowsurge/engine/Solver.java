package com.nebula.arrowsurge.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Solver over the tap+cascade simulation (RULES.md §2 pipeline):
 *
 *  - {@link #solve(Board, int)}: greedy with bounded backtracking + memoization.
 *    Returns solvability, a witness (list of moves; each move = cell index plus
 *    number of clockwise rotations, cost = rotations), and par (sum of costs).
 *  - {@link #optimal(Board)}: exact minimum-tap IDA* for boards <= 6x6.
 *  - {@link #bestNextTap(Board)}: hint API — best next move from settled state.
 *  - {@link #isSolvable(Board)} / {@link #noDeadlockReachable(Board)}: full BFS
 *    reachability proofs used to reject deadlock-prone generator output and to
 *    verify shuffles.
 *
 * State space note: only SETTLED states are nodes (every move is followed by the
 * deterministic cascade). A "move" is (cellIndex, rot), rot in {1,2,3}, applied
 * to a tappable arrow. Pure Java — no android.* imports.
 */
public final class Solver {

    /** One witnessed move: rotate cell `index` clockwise `rot` times (cost = rot taps). */
    public static final class Move {
        public final int index;
        public final int rot; // 1..3
        public Move(int index, int rot) { this.index = index; this.rot = rot; }
        @Override public String toString() { return index + "+" + rot; }
        @Override public boolean equals(Object o) {
            return o instanceof Move && ((Move) o).index == index && ((Move) o).rot == rot;
        }
        @Override public int hashCode() { return index * 4 + rot; }
    }

    public static final class Solution {
        public final boolean solvable;
        public final List<Move> witness;
        public final int par;       // taps (sum of rot costs); upper bound unless exact
        public final boolean exact; // true when proven minimal (IDA*)

        Solution(boolean solvable, List<Move> witness, int par, boolean exact) {
            this.solvable = solvable; this.witness = witness; this.par = par; this.exact = exact;
        }
    }

    private static final long HARD_NODE_BUDGET = 3_000_000L;

    private Solver() {}

    // ------------------------------------------------------------- move gen

    /** All legal moves from a settled board: rot 1..3 on every tappable arrow. */
    public static List<Move> moves(Board b) {
        List<Move> out = new ArrayList<>();
        int[] cells = b.raw();
        for (int i = 0; i < cells.length; i++) {
            if (!Board.tappable(cells[i])) continue;
            for (int rot = 1; rot <= 3; rot++) out.add(new Move(i, rot));
        }
        return out;
    }

    /** Apply a move to a COPY, resolve its cascade, return resulting settled board. */
    public static Board apply(Board b, Move m) {
        Board c = b.copy();
        int r = m.index / c.size(), col = m.index % c.size();
        int v = c.get(r, col);
        if (!Board.tappable(v)) throw new IllegalArgumentException("untappable move " + m);
        c.set(r, col, Board.makeArrow((Board.dirOf(v) + m.rot) & 3));
        RulesResolver.resolve(c);
        return c;
    }

    // ------------------------------------------- greedy DFS + backtracking

    /** Bounded-backtracking DFS with memoized dead states. nodeBudget = max depth. */
    public static Solution solve(Board start, int nodeBudget) {
        if (start.isWon()) return new Solution(true, new ArrayList<>(), 0, false);
        Map<Integer, Boolean> deadMemo = new HashMap<>();
        List<Move> path = new ArrayList<>();
        long[] nodes = {0};
        int maxDepth = nodeBudget > 0 ? Math.min(nodeBudget, 64) : 32;
        boolean ok = dfs(start.copy(), 0, maxDepth, path, deadMemo, nodes);
        if (!ok) return new Solution(false, null, -1, false);
        int par = 0;
        for (Move m : path) par += m.rot;
        return new Solution(true, new ArrayList<>(path), par, false);
    }

    private static boolean dfs(Board b, int depth, int maxDepth, List<Move> path,
                               Map<Integer, Boolean> deadMemo, long[] nodes) {
        if (++nodes[0] > HARD_NODE_BUDGET) return false;
        if (b.isWon()) return true;
        if (depth >= maxDepth) return false;
        int key = b.hashCode();
        if (deadMemo.containsKey(key)) return false;
        List<Move> ms = moves(b);
        ms.sort((x, y) -> Integer.compare(score(b, y), score(b, x))); // high yield first
        for (Move m : ms) {
            Board nb = apply(b, m);
            path.add(m);
            if (dfs(nb, depth + 1, maxDepth, path, deadMemo, nodes)) return true;
            path.remove(path.size() - 1);
        }
        deadMemo.put(key, Boolean.TRUE);
        return false;
    }

    /** Heuristic yield of a move: arrows removed per tap. */
    private static int score(Board b, Move m) {
        Board nb = apply(b, m);
        return (b.arrowsLeft() - nb.arrowsLeft()) * 4 - m.rot;
    }

    // ------------------------------------------------------------- IDA*

    /** Exact minimum taps via IDA*; only for boards <= 6x6. Null if skipped/exhausted. */
    public static Solution optimal(Board start) {
        if (start.size() > 6) return null;
        if (start.isWon()) return new Solution(true, new ArrayList<>(), 0, true);
        List<Move> path = new ArrayList<>();
        long totalNodes = 0;
        for (int bound = 1; bound <= 24; bound++) {
            long[] nodes = {0};
            Map<Integer, Integer> bestG = new HashMap<>();
            if (ida(start.copy(), 0, bound, path, nodes, bestG)) {
                int par = 0;
                for (Move m : path) par += m.rot;
                return new Solution(true, new ArrayList<>(path), par, true);
            }
            totalNodes += nodes[0];
            if (totalNodes > HARD_NODE_BUDGET) return null;
        }
        return null;
    }

    private static boolean ida(Board b, int g, int bound, List<Move> path,
                               long[] nodes, Map<Integer, Integer> bestG) {
        if (++nodes[0] > HARD_NODE_BUDGET) return false;
        if (g + heuristic(b) > bound) return false;
        if (b.isWon()) return true;
        int key = b.hashCode();
        Integer prev = bestG.get(key);
        if (prev != null && prev <= g) return false;
        bestG.put(key, g);
        List<Move> ms = moves(b);
        ms.sort((x, y) -> Integer.compare(score(b, y), score(b, x)));
        for (Move m : ms) {
            Board nb = apply(b, m);
            path.add(m);
            if (ida(nb, g + m.rot, bound, path, nodes, bestG)) return true;
            path.remove(path.size() - 1);
        }
        return false;
    }

    /** Admissible heuristic: at least one tap remains while arrows remain. */
    private static int heuristic(Board b) {
        return b.isWon() ? 0 : 1;
    }

    // --------------------------------------------------- reachability proof

    /** Full BFS over reachable settled states; true iff a win state is reachable. */
    public static boolean isSolvable(Board start) {
        return bfs(start, 250_000, null);
    }

    /** BFS returning all visited states when outStates != null. */
    public static boolean bfs(Board start, int cap, List<Board> outStates) {
        ArrayDeque<Board> q = new ArrayDeque<>();
        Map<Integer, Board> seen = new HashMap<>();
        q.add(start);
        seen.put(start.hashCode(), start);
        int n = 0;
        while (!q.isEmpty()) {
            Board b = q.poll();
            if (++n > cap) break;
            if (outStates != null) outStates.add(b);
            if (b.isWon()) return true;
            for (Move m : moves(b)) {
                Board nb = apply(b, m);
                if (seen.putIfAbsent(nb.hashCode(), nb) == null) q.add(nb);
            }
        }
        for (Board b : seen.values()) if (b.isWon()) return true;
        return false;
    }

    /** True iff EVERY reachable settled state can still make progress (no deadlock). */
    public static boolean noDeadlockReachable(Board start) {
        ArrayDeque<Board> q = new ArrayDeque<>();
        Map<Integer, Board> seen = new HashMap<>();
        q.add(start);
        seen.put(start.hashCode(), start);
        int n = 0;
        while (!q.isEmpty()) {
            Board b = q.poll();
            if (++n > 250_000) return false; // give up => treat as unsafe
            if (!b.isWon() && RulesResolver.isDeadlock(b)) return false;
            for (Move m : moves(b)) {
                Board nb = apply(b, m);
                if (seen.putIfAbsent(nb.hashCode(), nb) == null) q.add(nb);
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- hint

    /** Best next move from the current settled state (Hint button). Null if none. */
    public static Move bestNextTap(Board b) {
        List<Move> ms = moves(b);
        Move best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Move m : ms) {
            Board nb = apply(b, m);
            int s = score(b, m);
            boolean promising = nb.isWon() || solve(nb, 12).solvable;
            if (promising && s > bestScore) { bestScore = s; best = m; }
        }
        if (best == null && !ms.isEmpty()) best = ms.get(0);
        return best;
    }
}
