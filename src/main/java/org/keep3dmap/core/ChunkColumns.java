package org.keep3dmap.core;

import java.util.Arrays;

/**
 * Surface shell of one chunk: 256 columns, each with up to {@link #MAX_SEGMENTS} segments, top to bottom.
 * Immutable once built, so it can be shared between threads.
 */
public final class ChunkColumns {
    public static final int MAX_SEGMENTS = 4;
    public static final int COLUMNS = 256;

    private final int[] start;
    final short[] top;
    final short[] bottom;
    final int[] state;
    final boolean[] ground;

    ChunkColumns(int[] start, short[] top, short[] bottom, int[] state, boolean[] ground) {
        this.start = start;
        this.top = top;
        this.bottom = bottom;
        this.state = state;
        this.ground = ground;
    }

    public int first(int x, int z) {
        return start[(z << 4) | x];
    }

    public int end(int x, int z) {
        return start[((z << 4) | x) + 1];
    }

    public int size() {
        return start[COLUMNS];
    }

    public int top(int i) {
        return top[i];
    }

    public int bottom(int i) {
        return bottom[i];
    }

    public int state(int i) {
        return state[i];
    }

    public boolean ground(int i) {
        return ground[i];
    }

    int count(int column) {
        return start[column + 1] - start[column];
    }

    public ChunkColumns remap(int[] mapping) {
        int[] mapped = new int[state.length];
        for (int i = 0; i < state.length; i++) {
            mapped[i] = mapping[state[i]];
        }
        return new ChunkColumns(start, top, bottom, mapped, ground);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ChunkColumns c && Arrays.equals(start, c.start) && Arrays.equals(top, c.top)
                && Arrays.equals(bottom, c.bottom) && Arrays.equals(state, c.state) && Arrays.equals(ground, c.ground);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(top) + Arrays.hashCode(state);
    }

    /** Columns must be added in z-then-x order, segments of a column from top to bottom. */
    public static final class Builder {
        private final int[] start = new int[COLUMNS + 1];
        private final short[] top = new short[COLUMNS * MAX_SEGMENTS];
        private final short[] bottom = new short[COLUMNS * MAX_SEGMENTS];
        private final int[] state = new int[COLUMNS * MAX_SEGMENTS];
        private final boolean[] ground = new boolean[COLUMNS * MAX_SEGMENTS];
        private int column;
        private int size;

        public void add(int topY, int bottomY, int paletteIndex, boolean isGround) {
            if (size - start[column] >= MAX_SEGMENTS) {
                return;
            }
            top[size] = (short) topY;
            bottom[size] = (short) bottomY;
            state[size] = paletteIndex;
            ground[size] = isGround;
            size++;
        }

        public void endColumn() {
            start[++column] = size;
        }

        public ChunkColumns build() {
            if (column != COLUMNS) {
                throw new IllegalStateException("Expected 256 columns, got " + column);
            }
            return new ChunkColumns(start, Arrays.copyOf(top, size), Arrays.copyOf(bottom, size),
                    Arrays.copyOf(state, size), Arrays.copyOf(ground, size));
        }
    }
}
