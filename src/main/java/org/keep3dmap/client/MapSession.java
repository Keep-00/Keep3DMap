package org.keep3dmap.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.keep3dmap.Keep3DMap;
import org.keep3dmap.core.ChunkColumns;
import org.keep3dmap.core.RegionCodec;
import org.keep3dmap.core.RegionData;
import org.keep3dmap.core.TileMesher;

/** Explored data of one world + dimension (+ height band). Disk access runs on virtual threads. */
public final class MapSession implements TileMesher.Source {
    public record TilePos(int x, int z) {
    }

    private static final class Entry {
        final RegionData data = new RegionData();
        CompletableFuture<Void> loaded;
        CompletableFuture<Void> saving = CompletableFuture.completedFuture(null);
        volatile boolean dirty;
    }

    private final Path directory;
    private final Map<Long, Entry> regions = new ConcurrentHashMap<>();
    private final ExecutorService io = Executors.newVirtualThreadPerTaskExecutor();
    /** Tiles whose meshes are out of date; drained by the renderer. */
    public final Set<TilePos> invalid = ConcurrentHashMap.newKeySet();

    public MapSession(Path directory) {
        this.directory = directory;
    }

    private static long key(int x, int z) {
        return (long) x << 32 | (z & 0xFFFFFFFFL);
    }

    private Path file(int x, int z) {
        return directory.resolve("r." + x + "." + z + ".k3r");
    }

    private Entry entry(int regionX, int regionZ) {
        return regions.computeIfAbsent(key(regionX, regionZ), k -> {
            Entry e = new Entry();
            e.loaded = CompletableFuture.runAsync(() -> load(e, regionX, regionZ), io);
            return e;
        });
    }

    private void load(Entry entry, int x, int z) {
        Path file = file(x, z);
        if (!Files.exists(file)) {
            return;
        }
        try {
            entry.data.mergeMissing(RegionCodec.read(file));
            int tiles = RegionData.BLOCKS / TileMesher.TILE;
            for (int tz = -1; tz <= tiles; tz++) {
                for (int tx = -1; tx <= tiles; tx++) {
                    invalid.add(new TilePos(x * tiles + tx, z * tiles + tz));
                }
            }
        } catch (IOException | RuntimeException e) {
            Keep3DMap.LOGGER.error("Could not read {}", file, e);
            try {
                Files.move(file, file.resolveSibling(file.getFileName() + ".corrupt"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveError) {
                Keep3DMap.LOGGER.error("Could not set aside {}", file, moveError);
            }
        }
    }

    /** Starts loading the region that contains a tile. */
    public void require(TilePos tile) {
        int perRegion = RegionData.BLOCKS / TileMesher.TILE;
        entry(Math.floorDiv(tile.x(), perRegion), Math.floorDiv(tile.z(), perRegion));
    }

    public void put(int chunkX, int chunkZ, RegionData scratch) {
        ChunkColumns columns = scratch.chunk(0, 0);
        Entry e = entry(chunkX >> 5, chunkZ >> 5);
        int[] mapping = new int[scratch.paletteSnapshot().size()];
        for (int i = 0; i < mapping.length; i++) {
            mapping[i] = e.data.paletteIndex(scratch.paletteEntry(i));
        }
        if (!e.data.put(chunkX & 31, chunkZ & 31, columns.remap(mapping))) {
            return;
        }
        e.dirty = true;
        // A border chunk also changes the walls and shading of neighbor tiles.
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                invalid.add(new TilePos(Math.floorDiv((chunkX + dx) * 16, TileMesher.TILE),
                        Math.floorDiv((chunkZ + dz) * 16, TileMesher.TILE)));
            }
        }
    }

    @Override
    public ChunkColumns chunk(int chunkX, int chunkZ) {
        Entry e = regions.get(key(chunkX >> 5, chunkZ >> 5));
        return e == null ? null : e.data.chunk(chunkX & 31, chunkZ & 31);
    }

    @Override
    public RegionData region(int chunkX, int chunkZ) {
        return regions.get(key(chunkX >> 5, chunkZ >> 5)).data;
    }

    public void flush() {
        regions.forEach((key, e) -> {
            if (!e.dirty || !e.saving.isDone()) {
                return;
            }
            e.dirty = false;
            int x = (int) (key >> 32);
            int z = (int) (long) key;
            // Saving waits for the load, so a partial region never replaces the file.
            e.saving = e.loaded.thenRunAsync(() -> {
                try {
                    RegionCodec.write(e.data, file(x, z));
                } catch (IOException error) {
                    e.dirty = true;
                    Keep3DMap.LOGGER.error("Could not save region {} {}", x, z, error);
                }
            }, io);
        });
    }

    /** Saves everything and waits. */
    public void close() {
        regions.values().forEach(e -> e.saving.join());
        flush();
        regions.values().forEach(e -> e.saving.join());
        io.close();
    }
}
