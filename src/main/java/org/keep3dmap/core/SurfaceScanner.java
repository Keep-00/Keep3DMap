package org.keep3dmap.core;

/** Walks one column downwards and keeps only what can be seen from above. */
public final class SurfaceScanner {
    public static final int MAX_DEPTH = 48;

    public enum Kind {
        /** Air and blocks without collision (flowers, torches). */
        EMPTY,
        /** Leaves, logs, water, glass, slabs: kept, but the scan continues below. */
        ELEVATED,
        /** Opaque full block: ends the scan. */
        GROUND
    }

    public interface Column {
        Kind kind(int y);

        /** Palette index of the block at y; only called for non-empty blocks. */
        int paletteIndex(int y);
    }

    private SurfaceScanner() {
    }

    public static void scan(Column column, int startY, int minY, ChunkColumns.Builder out) {
        int segments = 0;
        int runTop = 0;
        int runBottom = 0;
        int runState = -1;
        int limit = minY;
        boolean found = false;
        for (int y = startY; y >= limit; y--) {
            Kind kind = column.kind(y);
            int state = kind == Kind.EMPTY ? -1 : column.paletteIndex(y);
            if (runState >= 0 && (kind != Kind.ELEVATED || state != runState)) {
                out.add(runTop, runBottom, runState, false);
                segments++;
                runState = -1;
            }
            if (kind == Kind.EMPTY) {
                continue;
            }
            if (!found) {
                found = true;
                limit = Math.max(minY, y - MAX_DEPTH);
            }
            if (kind == Kind.GROUND) {
                out.add(y, y, state, true);
                out.endColumn();
                return;
            }
            // The last slot is reserved for the ground below canopies and water.
            if (runState < 0 && segments < ChunkColumns.MAX_SEGMENTS - 1) {
                runState = state;
                runTop = y;
            }
            if (runState >= 0) {
                runBottom = y;
            }
        }
        if (runState >= 0) {
            out.add(runTop, runBottom, runState, false);
        }
        out.endColumn();
    }
}
