package org.keep3dmap.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CoreTest {
    private static ChunkColumns flat(int y, int state) {
        ChunkColumns.Builder b = new ChunkColumns.Builder();
        for (int i = 0; i < ChunkColumns.COLUMNS; i++) {
            b.add(y, y, state, true);
            b.endColumn();
        }
        return b.build();
    }

    @Test
    void scannerKeepsCanopyAndGroundOnly() {
        // 70: leaves, 66-69: air, 65: ground, below: more ground
        SurfaceScanner.Column column = new SurfaceScanner.Column() {
            public SurfaceScanner.Kind kind(int y) {
                if (y == 70) return SurfaceScanner.Kind.ELEVATED;
                return y <= 65 ? SurfaceScanner.Kind.GROUND : SurfaceScanner.Kind.EMPTY;
            }

            public int paletteIndex(int y) {
                return y == 70 ? 1 : 0;
            }
        };
        ChunkColumns.Builder b = new ChunkColumns.Builder();
        for (int i = 0; i < ChunkColumns.COLUMNS; i++) {
            SurfaceScanner.scan(column, 70, -64, b);
        }
        ChunkColumns c = b.build();
        assertEquals(2, c.end(0, 0) - c.first(0, 0));
        assertEquals(70, c.top(0));
        assertEquals(65, c.top(1));
    }

    @Test
    void regionRoundTrip(@TempDir Path dir) throws IOException {
        RegionData region = new RegionData();
        int stone = region.paletteIndex(new PaletteEntry("minecraft:stone", 0x707070));
        region.put(3, 5, flat(-20, stone));
        Path file = dir.resolve("r.0.0.k3r");
        RegionCodec.write(region, file);
        RegionData read = RegionCodec.read(file);
        assertEquals(region.chunk(3, 5), read.chunk(3, 5));
        assertEquals(region.paletteSnapshot(), read.paletteSnapshot());
    }

    @Test
    void corruptFileThrows(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad.k3r");
        Files.write(file, new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9});
        assertThrows(IOException.class, () -> RegionCodec.read(file));
    }

    @Test
    void loadedDataNeverOverwritesLiveData() {
        RegionData live = new RegionData();
        live.put(0, 0, flat(70, live.paletteIndex(new PaletteEntry("a", 1))));
        RegionData disk = new RegionData();
        int b = disk.paletteIndex(new PaletteEntry("b", 2));
        disk.put(0, 0, flat(10, b));
        disk.put(1, 0, flat(10, b));
        live.mergeMissing(disk);
        assertEquals(70, live.chunk(0, 0).top(0));
        assertEquals("b", live.paletteEntry(live.chunk(1, 0).state(0)).block());
    }

    @Test
    void flatTerrainIsOneTopQuadPlusBorderSkirt() {
        RegionData region = new RegionData();
        region.put(0, 0, flat(64, region.paletteIndex(new PaletteEntry("s", 0x808080))));
        TileMesher.Source source = new TileMesher.Source() {
            public ChunkColumns chunk(int x, int z) {
                return x >= 0 && x < 32 && z >= 0 && z < 32 ? region.chunk(x, z) : null;
            }

            public RegionData region(int x, int z) {
                return region;
            }
        };
        TileMesher.Mesh mesh = new TileMesher(source, PaletteEntry::mapColor).build(0, 0, 1);
        // 1 merged top face and 16 skirt faces on each of the 4 explored edges.
        assertEquals(1 + 4 * 16, mesh.quads());
        assertEquals(mesh.quads() * 4 * TileMesher.STRIDE, mesh.vertices().remaining());
    }
}
