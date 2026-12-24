package com.nebula.arrowsurge.engine;

/**
 * Direction constants for Arrow Surge.
 *
 * Indices are CLOCKWISE ordered: 0=UP, 1=RIGHT, 2=DOWN, 3=LEFT.
 * A clockwise rotation (one tap) is {@code (dir + 1) & 3}.
 *
 * Pure Java — never import android.* in this package.
 */
public final class Dir {
    public static final int UP = 0;
    public static final int RIGHT = 1;
    public static final int DOWN = 2;
    public static final int LEFT = 3;

    /** Row delta per direction (UP, RIGHT, DOWN, LEFT). */
    public static final int[] DR = {-1, 0, 1, 0};
    /** Column delta per direction. */
    public static final int[] DC = {0, 1, 0, -1};

    /** 'U','R','D','L' char per direction. */
    public static final char[] CH = {'U', 'R', 'D', 'L'};

    private Dir() {}

    /** Rotate 90 degrees clockwise. */
    public static int cw(int dir) {
        return (dir + 1) & 3;
    }

    /** Rotate 90 degrees counter-clockwise. */
    public static int ccw(int dir) {
        return (dir + 3) & 3;
    }

    /** Parse a direction char ('U','R','D','L'); -1 on failure. */
    public static int parse(char c) {
        switch (c) {
            case 'U': return UP;
            case 'R': return RIGHT;
            case 'D': return DOWN;
            case 'L': return LEFT;
            default: return -1;
        }
    }
}
