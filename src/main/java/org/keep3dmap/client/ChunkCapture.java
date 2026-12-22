package org.keep3dmap.client;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.keep3dmap.core.ChunkColumns;
import org.keep3dmap.core.PaletteEntry;
import org.keep3dmap.core.RegionData;
import org.keep3dmap.core.SurfaceScanner;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Reads loaded chunks on the client thread, within a time budget per tick. */
public final class ChunkCapture {
    private static final long DEBOUNCE_TICKS = 30;

    private final Set<ChunkPos> queue = new LinkedHashSet<>();
    private final Set<ChunkPos> captured = new HashSet<>();
    private final Map<ChunkPos, Long> dirty = new HashMap<>();
    private long ticks;

    public void loaded(ChunkPos pos) {
        captured.remove(pos);
    }

    public void changed(ChunkPos pos) {
        if (captured.contains(pos)) {
            dirty.putIfAbsent(pos, ticks);
        }
    }

    public void unloading(MapSession session, ClientLevel level, LevelChunk chunk, int playerY) {
        ChunkPos pos = chunk.getPos();
        if (dirty.remove(pos) != null) {
            capture(session, level, chunk, playerY);
        }
        captured.remove(pos);
        queue.remove(pos);
    }

    public void tick(MapSession session, ClientLevel level, BlockPos player) {
        ticks++;
        int radius = MapConfig.CAPTURE_RADIUS.get();
        int cx = player.getX() >> 4;
        int cz = player.getZ() >> 4;
        if (ticks % 10 == 1) {
            queue.clear();
            // Rings, so the nearest chunks come first.
            for (int r = 0; r <= radius; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dx = -r; dx <= r; dx++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                            continue;
                        }
                        ChunkPos pos = new ChunkPos(cx + dx, cz + dz);
                        if (!captured.contains(pos)) {
                            queue.add(pos);
                        }
                    }
                }
            }
        }
        long deadline = System.nanoTime() + (long) (MapConfig.CAPTURE_BUDGET_MS.get() * 1_000_000);
        // Changed chunks leave the map only once they were actually re-read.
        var changes = dirty.entrySet().iterator();
        while (changes.hasNext() && System.nanoTime() < deadline) {
            var change = changes.next();
            if (ticks - change.getValue() < DEBOUNCE_TICKS) {
                continue;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(change.getKey().x(), change.getKey().z());
            if (chunk != null) {
                capture(session, level, chunk, player.getY());
            }
            changes.remove();
        }
        var iterator = queue.iterator();
        while (iterator.hasNext() && System.nanoTime() < deadline) {
            ChunkPos pos = iterator.next();
            iterator.remove();
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
            if (chunk != null) {
                capture(session, level, chunk, player.getY());
                captured.add(pos);
            }
        }
    }

    private void capture(MapSession session, ClientLevel level, LevelChunk chunk, int playerY) {
        ChunkPos pos = chunk.getPos();
        RegionData scratch = new RegionData();
        ChunkColumns.Builder builder = new ChunkColumns.Builder();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int minY = level.getMinY();
        boolean ceiling = level.dimensionType().hasCeiling();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int worldX = pos.getMinBlockX() + x;
                int worldZ = pos.getMinBlockZ() + z;
                int start = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                if (ceiling) {
                    // Under a roof: start near the player and look for the first open space.
                    start = Math.min(start, playerY + 16);
                    while (start > minY && !chunk.getBlockState(cursor.set(worldX, start, worldZ)).isAir()) {
                        start--;
                    }
                }
                SurfaceScanner.scan(new SurfaceScanner.Column() {
                    private BlockState state;

                    @Override
                    public SurfaceScanner.Kind kind(int y) {
                        state = chunk.getBlockState(cursor.set(worldX, y, worldZ));
                        if (state.isAir() || (state.getFluidState().isEmpty()
                                && state.getCollisionShape(level, cursor).isEmpty())) {
                            return SurfaceScanner.Kind.EMPTY;
                        }
                        if (!state.isSolidRender() || isTreeTrunk(state)) {
                            return SurfaceScanner.Kind.ELEVATED;
                        }
                        return SurfaceScanner.Kind.GROUND;
                    }

                    @Override
                    public int paletteIndex(int y) {
                        return scratch.paletteIndex(entry(level, state, cursor));
                    }
                }, start, minY, builder);
            }
        }
        scratch.put(0, 0, builder.build());
        session.put(pos.x(), pos.z(), scratch);
    }

    /** Logs are opaque, but the ground below them still matters. */
    private static boolean isTreeTrunk(BlockState state) {
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return path.endsWith("_log") || path.endsWith("_wood") || path.endsWith("_stem");
    }

    private static PaletteEntry entry(ClientLevel level, BlockState state, BlockPos pos) {
        String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return new PaletteEntry(name, state.getMapColor(level, pos).col, tint(level, name, pos));
    }

    private static int tint(ClientLevel level, String name, BlockPos pos) {
        boolean water = name.equals("minecraft:water");
        boolean grass = name.equals("minecraft:grass_block") || name.endsWith("fern") || name.endsWith("short_grass");
        boolean foliage = name.equals("minecraft:vine") || (name.endsWith("_leaves") && !name.contains("cherry")
                && !name.contains("azalea") && !name.contains("pale"));
        if (!water && !grass && !foliage) {
            return PaletteEntry.NO_TINT;
        }
        Biome biome = level.getBiome(pos).value();
        int color = water ? biome.getWaterColor()
                : grass ? biome.getGrassColor(pos.getX(), pos.getZ()) : biome.getFoliageColor();
        // Rounded so that biome blending does not explode the palette.
        return color & 0xF8F8F8;
    }
}
