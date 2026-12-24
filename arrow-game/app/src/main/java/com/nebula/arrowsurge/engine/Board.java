package com.nebula.arrowsurge.engine;

/**
 * Board state for the Arrow Surge engine. Explicit, non-aliased cell encoding
 * (replaces the old bit-packed representation that had range bugs).
 *
 * Cell int encoding — disjoint numeric ranges decoded by {@link #kind(int)}
 * (see the constant block below for the authoritative table):
 * <ul>
 *   <li>EMPTY = 0 — ray passes through</li>
 *   <li>plain arrow 1..4 — JSON chars 'U','R','D','L'</li>
 *   <li>frozen arrow 8..11 — JSON chars 'u','r','d','l'; thaws when an
 *       orthogonally adjacent arrow launches</li>
 *   <li>STONE = 16 — JSON char 'S', immovable blocker</li>
 *   <li>portal pad 24..39 — JSON chars 'a'..'p'; paired floor tiles, never consumed</li>
 *   <li>locked arrow 48 + 8*rem + dir (rem 1..3) — JSON chars '1','2','3' plus a
 *       companion "ldirs" string carrying each locked arrow's direction in row-major
 *       order; untappable and non-launching while locked</li>
 * </ul>
 */
public final class Board {

    // ---------------------------------------------------------------- encoding
    // Values are allocated from DISJOINT ranges with generous gaps:
    //   EMPTY        = 0
    //   plain arrow  = 1..4            (dir 0..3)
    //   frozen arrow = 8..11           (dir 0..3)
    //   stone        = 16
    //   portal pad   = 24..39          (pairId 0..15)
    //   locked arrow = 48 + 8*rem + dir, rem = remaining launches 1..3, dir 0..3
    //                  -> n=1: 56..59, n=2: 64..67, n=3: 72..75
    public static final int EMPTY = 0;
    public static final int PLAIN_LO = 1;    // 1..4
    public static final int FROZEN_LO = 8;   // 8..11
    public static final int STONE = 16;
    public static final int PORTAL_LO = 24;  // 24..39
    public static final int LOCKED_BASE = 48;
    public static final int LOCKED_STRIDE = 8;

    public static final int K_EMPTY = 0, K_ARROW = 1, K_FROZEN = 2,
                            K_LOCKED = 3, K_STONE = 4, K_PORTAL = 5;

    private final int size;
    private final int[] cells; // row-major, length size*size

    public Board(int size) {
        if (size < 2 || size > 12) throw new IllegalArgumentException("bad size " + size);
        this.size = size;
        this.cells = new int[size * size];
    }

    private Board(int size, int[] cells) {
        this.size = size;
        this.cells = cells;
    }

    public int size() { return size; }
    public int idx(int r, int c) { return r * size + c; }
    public boolean inBounds(int r, int c) { return r >= 0 && r < size && c >= 0 && c < size; }
    public int get(int r, int c) { return cells[idx(r, c)]; }
    public void set(int r, int c, int v) { cells[idx(r, c)] = v; }
    public int[] raw() { return cells; }

    public Board copy() { return new Board(size, cells.clone()); }

    public static Board fromCells(int size, int[] cells) {
        if (cells.length != size * size) throw new IllegalArgumentException("cell count mismatch");
        return new Board(size, cells.clone());
    }

    // ------------------------------------------------------------------ kinds

    public static int kind(int v) {
        if (v == EMPTY) return K_EMPTY;
        if (v >= PLAIN_LO && v <= PLAIN_LO + 3) return K_ARROW;
        if (v >= FROZEN_LO && v <= FROZEN_LO + 3) return K_FROZEN;
        if (v == STONE) return K_STONE;
        if (v >= PORTAL_LO && v <= PORTAL_LO + 15) return K_PORTAL;
        if (v >= LOCKED_BASE + LOCKED_STRIDE && v <= LOCKED_BASE + 3 * LOCKED_STRIDE + 3)
            return K_LOCKED;
        throw new IllegalArgumentException("bad cell value " + v);
    }

    /** direction of any arrow-like value (plain, frozen, locked); -1 otherwise. */
    public static int dirOf(int v) {
        int k = kind(v);
        switch (k) {
            case K_ARROW: return v - PLAIN_LO;
            case K_FROZEN: return v - FROZEN_LO;
            case K_LOCKED: return (v - LOCKED_BASE) % LOCKED_STRIDE;
            default: return -1;
        }
    }

    public static int makeArrow(int dir) { return PLAIN_LO + dir; }
    public static int makeFrozen(int dir) { return FROZEN_LO + dir; }
    /** locked arrow needing {@code count} further launches before unlocking (1..3). */
    public static int makeLocked(int dir, int count) {
        if (count < 1 || count > 3) throw new IllegalArgumentException("lock count 1..3");
        return LOCKED_BASE + count * LOCKED_STRIDE + dir;
    }
    public static int lockCount(int v) { return (v - LOCKED_BASE) / LOCKED_STRIDE; }
    public static int portalId(int v) { return v - PORTAL_LO; }
    public static int makePortal(int pairId) {
        if (pairId < 0 || pairId > 15) throw new IllegalArgumentException("portal id 0..15");
        return PORTAL_LO + pairId;
    }

    /** Decrement a lock; when remaining hits 0 the arrow becomes plain. */
    public static int unlockStep(int v) {
        int dir = dirOf(v);
        int n = lockCount(v);
        if (n <= 1) return makeArrow(dir);
        return makeLocked(dir, n - 1);
    }

    /** true if tapping this value rotates it (plain arrows only). */
    public static boolean tappable(int v) { return v >= PLAIN_LO && v <= PLAIN_LO + 3; }

    /** true if this value is an arrow that must be removed to win. */
    public static boolean isArrowish(int v) {
        int k = kind(v);
        return k == K_ARROW || k == K_FROZEN || k == K_LOCKED;
    }

    /** Rotate clockwise one tap. Only valid for plain arrows. Returns new value or -1. */
    public int rotateCW(int r, int c) {
        int v = get(r, c);
        if (!tappable(v)) return -1;
        int nv = PLAIN_LO + Dir.cw(v - PLAIN_LO);
        set(r, c, nv);
        return nv;
    }

    /** Thaw a frozen arrow into a plain arrow with same direction. Returns new value or -1. */
    public int thaw(int r, int c) {
        int v = get(r, c);
        if (kind(v) != K_FROZEN) return -1;
        int nv = makeArrow(dirOf(v));
        set(r, c, nv);
        return nv;
    }

    // ------------------------------------------------------------- ray / launch

    /**
     * An arrow LAUNCHES iff its straight ray to the board edge crosses no occupied
     * cell (RULES.md §3). Frozen/locked arrows never launch themselves but still
     * block rays. Portal pads redirect the ray to their partner keeping direction
     * (RULES.md §6 Z5): after exiting, the ray continues from just past the partner.
     */
    public boolean canLaunch(int r, int c) {
        int v = get(r, c);
        if (kind(v) != K_ARROW) return false;
        return rayClear(r, c, dirOf(v), 0);
    }

    /** Ray trace with up to 4 portal hops (loop guard). */
    private boolean rayClear(int r0, int c0, int dir, int hops) {
        int r = r0, c = c0;
        while (true) {
            r += Dir.DR[dir];
            c += Dir.DC[dir];
            if (!inBounds(r, c)) return true; // reached edge unobstructed
            int v = get(r, c);
            if (v == EMPTY) continue;
            if (kind(v) == K_PORTAL && hops < 4) {
                int pid = portalId(v);
                int pr = -1, pc = -1;
                for (int i = 0; i < cells.length; i++) {
                    int cv = cells[i];
                    if (cv >= PORTAL_LO && cv <= PORTAL_LO + 15 && portalId(cv) == pid) {
                        int cr = i / size, cc = i % size;
                        if (cr != r || cc != c) { pr = cr; pc = cc; break; }
                    }
                }
                if (pr < 0) return false; // orphan pad blocks like a stone
                return rayClear(pr, pc, dir, hops + 1);
            }
            return false; // blocked by arrow / stone / frozen / locked / orphan pad
        }
    }

    /** Number of arrows remaining (any kind that must be cleared). */
    public int arrowsLeft() {
        int n = 0;
        for (int v : cells) if (isArrowish(v)) n++;
        return n;
    }

    /** Row-major index of first launchable arrow, or -1. Allocation-free. */
    public int firstLaunchableIndex() {
        for (int i = 0; i < cells.length; i++) {
            if (canLaunch(i / size, i % size)) return i;
        }
        return -1;
    }

    /** First launchable arrow in ROW-MAJOR order, or null. int[2] = {r,c}. */
    public int[] firstLaunchableRowMajor() {
        int i = firstLaunchableIndex();
        return i < 0 ? null : new int[]{i / size, i % size};
    }

    /** Stable ("settled") board = zero launchable arrows (RULES.md §5). */
    public boolean isStable() {
        return firstLaunchableIndex() < 0;
    }

    /** Win = every arrow removed (stones/pads may remain). */
    public boolean isWon() {
        return arrowsLeft() == 0;
    }

    /** Compact char encoding used by level JSON (RULES.md §10). Round-trips losslessly. */
    public String encode() {
        StringBuilder sb = new StringBuilder(cells.length);
        for (int v : cells) {
            switch (kind(v)) {
                case K_EMPTY: sb.append('.'); break;
                case K_ARROW: sb.append(Dir.CH[dirOf(v)]); break;
                case K_FROZEN: sb.append(Character.toLowerCase(Dir.CH[dirOf(v)])); break;
                case K_LOCKED: sb.append((char) ('0' + lockCount(v))); break;
                case K_STONE: sb.append('S'); break;
                case K_PORTAL: sb.append((char) ('a' + portalId(v))); break;
            }
        }
        return sb.toString();
    }

    /** Decode compact chars. Locked arrows need directions supplied via {@code lockedDirs}
     *  (row-major, one char per locked cell in scan order); pass null to default all to UP. */
    public static Board decode(int size, String s, String lockedDirs) {
        Board b = new Board(size);
        if (s.length() != size * size) throw new IllegalArgumentException("cells length mismatch");
        int li = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            int v;
            if (ch == '.') v = EMPTY;
            else if (ch == 'S') v = STONE;
            else if (ch >= '1' && ch <= '3') {
                int d = Dir.UP;
                if (lockedDirs != null && li < lockedDirs.length()) {
                    int pd = Dir.parse(lockedDirs.charAt(li));
                    if (pd >= 0) d = pd;
                }
                li++;
                v = makeLocked(d, ch - '0');
            } else if (ch >= 'a' && ch <= 'p') v = makePortal(ch - 'a');
            else {
                int d = Dir.parse(Character.toUpperCase(ch));
                if (d < 0) throw new IllegalArgumentException("bad cell char '" + ch + "'");
                v = Character.isLowerCase(ch) ? makeFrozen(d) : makeArrow(d);
            }
            b.cells[i] = v;
        }
        return b;
    }

    public static Board decode(int size, String s) { return decode(size, s, null); }

    /** Collect the locked-arrow directions in row-major order (for encode round-trip). */
    public String lockedDirs() {
        StringBuilder sb = new StringBuilder();
        for (int v : cells) if (kind(v) == K_LOCKED) sb.append(Dir.CH[dirOf(v)]);
        return sb.toString();
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Board)) return false;
        Board b = (Board) o;
        return size == b.size && java.util.Arrays.equals(cells, b.cells);
    }

    @Override
    public int hashCode() {
        return 31 * size + java.util.Arrays.hashCode(cells);
    }
}
