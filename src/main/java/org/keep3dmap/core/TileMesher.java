package org.keep3dmap.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.ToIntFunction;

/**
 * Builds the quads of a 128 x 128 block tile. Vertex layout: 3 floats (position, relative to the tile
 * origin in x/z, absolute in y) followed by RGBA bytes.
 */
public final class TileMesher {
    public static final int TILE = 128;
    public static final int STRIDE = 16;
    private static final int SKIRT = 4;

    /** Returns the chunk, or null when it was never explored. */
    public interface Source {
        ChunkColumns chunk(int chunkX, int chunkZ);

        /** Region holding the palette of that chunk; only called when chunk() is not null. */
        RegionData region(int chunkX, int chunkZ);
    }

    public record Mesh(ByteBuffer vertices, int quads, int minY, int maxY) {
    }

    private record Column(ChunkColumns chunk, RegionData region, int first, int end) {
    }

    private final Source source;
    private final ToIntFunction<PaletteEntry> colors;
    private ByteBuffer buffer = ByteBuffer.allocate(64 * 1024).order(ByteOrder.nativeOrder());
    private int quads;
    private int minY = Integer.MAX_VALUE;
    private int maxY = Integer.MIN_VALUE;

    public TileMesher(Source source, ToIntFunction<PaletteEntry> colors) {
        this.source = source;
        this.colors = colors;
    }

    private Column column(int x, int z) {
        ChunkColumns c = source.chunk(x >> 4, z >> 4);
        if (c == null) {
            return null;
        }
        return new Column(c, source.region(x >> 4, z >> 4), c.first(x & 15, z & 15), c.end(x & 15, z & 15));
    }

    /** @param step blocks per cell: 1, 2, 4 or 8 */
    public Mesh build(int tileX, int tileZ, int step) {
        int n = TILE / step;
        int originX = tileX * TILE;
        int originZ = tileZ * TILE;
        int half = step / 2;
        Column[] cells = new Column[(n + 2) * (n + 2)];
        for (int z = -1; z <= n; z++) {
            for (int x = -1; x <= n; x++) {
                cells[(z + 1) * (n + 2) + x + 1] = column(originX + x * step + half, originZ + z * step + half);
            }
        }
        int[][] topY = new int[ChunkColumns.MAX_SEGMENTS][n * n];
        int[][] topColor = new int[ChunkColumns.MAX_SEGMENTS][n * n];
        for (int[] layer : topColor) {
            Arrays.fill(layer, 0);
        }
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                Column cell = cells[(z + 1) * (n + 2) + x + 1];
                if (cell == null) {
                    continue;
                }
                Column northWest = cells[z * (n + 2) + x];
                for (int i = cell.first, layer = 0; i < cell.end; i++, layer++) {
                    int rgb = colors.applyAsInt(cell.region.paletteEntry(cell.chunk.state(i)));
                    int y = cell.chunk.top(i) + 1;
                    float shade = 1f;
                    if (layer == 0 && northWest != null && northWest.first < northWest.end) {
                        // Hillshade keeps the relief readable in the top-down view.
                        int slope = cell.chunk.top(i) - northWest.chunk.top(northWest.first);
                        shade = 1f + Math.max(-3, Math.min(3, slope)) * 0.06f;
                    }
                    topY[layer][z * n + x] = y;
                    topColor[layer][z * n + x] = shade(rgb, shade);
                    sides(cells, n, x, z, step, cell, i, rgb);
                }
            }
        }
        for (int layer = 0; layer < ChunkColumns.MAX_SEGMENTS; layer++) {
            greedyTops(topY[layer], topColor[layer], n, step);
        }
        ByteBuffer out = ByteBuffer.allocateDirect(buffer.position()).order(ByteOrder.nativeOrder());
        out.put(buffer.flip()).flip();
        return new Mesh(out, quads, quads == 0 ? 0 : minY, quads == 0 ? 0 : maxY);
    }

    private void greedyTops(int[] ys, int[] colorsByCell, int n, int step) {
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int color = colorsByCell[z * n + x];
                if (color == 0) {
                    continue;
                }
                int y = ys[z * n + x];
                int width = 1;
                while (x + width < n && colorsByCell[z * n + x + width] == color && ys[z * n + x + width] == y) {
                    width++;
                }
                int depth = 1;
                grow:
                while (z + depth < n) {
                    for (int i = x; i < x + width; i++) {
                        if (colorsByCell[(z + depth) * n + i] != color || ys[(z + depth) * n + i] != y) {
                            break grow;
                        }
                    }
                    depth++;
                }
                for (int dz = 0; dz < depth; dz++) {
                    Arrays.fill(colorsByCell, (z + dz) * n + x, (z + dz) * n + x + width, 0);
                }
                float x0 = x * step;
                float z0 = z * step;
                float x1 = (x + width) * step;
                float z1 = (z + depth) * step;
                quad(color, x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0);
            }
        }
    }

    /** Emits the parts of this segment's four walls that no neighbor segment covers. */
    private void sides(Column[] cells, int n, int x, int z, int step, Column cell, int i, int rgb) {
        int top = cell.chunk.top(i) + 1;
        boolean ground = cell.chunk.ground(i);
        float x0 = x * step;
        float z0 = z * step;
        float x1 = x0 + step;
        float z1 = z0 + step;
        for (int side = 0; side < 4; side++) {
            int nx = x + (side == 2 ? -1 : side == 3 ? 1 : 0);
            int nz = z + (side == 0 ? -1 : side == 1 ? 1 : 0);
            Column other = cells[(nz + 1) * (n + 2) + nx + 1];
            int low = ground ? Integer.MIN_VALUE : cell.chunk.bottom(i);
            if (ground && (other == null || other.first == other.end || !other.chunk.ground(other.end - 1))) {
                low = top - SKIRT;
            }
            int color = shade(rgb, side < 2 ? 0.8f : 0.65f);
            // Neighbor segments are ordered top to bottom, so the visible gaps are found in one pass.
            int current = top;
            if (other != null) {
                for (int j = other.first; j < other.end && current > low; j++) {
                    int otherTop = other.chunk.top(j) + 1;
                    int otherBottom = other.chunk.ground(j) ? Integer.MIN_VALUE : other.chunk.bottom(j);
                    if (otherTop < current) {
                        wall(color, side, x0, z0, x1, z1, current, Math.max(otherTop, low));
                    }
                    current = Math.min(current, otherBottom);
                }
            }
            if (current > low && low != Integer.MIN_VALUE) {
                wall(color, side, x0, z0, x1, z1, current, low);
            }
        }
    }

    private void wall(int color, int side, float x0, float z0, float x1, float z1, int high, int low) {
        if (high <= low) {
            return;
        }
        switch (side) {
            case 0 -> quad(color, x0, high, z0, x1, high, z0, x1, low, z0, x0, low, z0);
            case 1 -> quad(color, x0, high, z1, x0, low, z1, x1, low, z1, x1, high, z1);
            case 2 -> quad(color, x0, high, z0, x0, low, z0, x0, low, z1, x0, high, z1);
            default -> quad(color, x1, high, z0, x1, high, z1, x1, low, z1, x1, low, z0);
        }
    }

    private static int shade(int rgb, float factor) {
        int r = Math.min(255, (int) (((rgb >> 16) & 255) * factor));
        int g = Math.min(255, (int) (((rgb >> 8) & 255) * factor));
        int b = Math.min(255, (int) ((rgb & 255) * factor));
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private void quad(int argb, float... xyz) {
        if (buffer.remaining() < STRIDE * 4) {
            ByteBuffer bigger = ByteBuffer.allocate(buffer.capacity() * 2).order(ByteOrder.nativeOrder());
            bigger.put(buffer.flip());
            buffer = bigger;
        }
        for (int v = 0; v < 4; v++) {
            float y = xyz[v * 3 + 1];
            minY = Math.min(minY, (int) y);
            maxY = Math.max(maxY, (int) y);
            buffer.putFloat(xyz[v * 3]).putFloat(y).putFloat(xyz[v * 3 + 2]);
            buffer.put((byte) (argb >> 16)).put((byte) (argb >> 8)).put((byte) argb).put((byte) 255);
        }
        quads++;
    }
}
