package org.keep3dmap.client;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.keep3dmap.Keep3DMap;
import org.keep3dmap.core.TileMesher;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.GuiRenderPipelineVariant;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

/** GPU tile cache and draw calls. Render thread only, except for the mesh workers. */
public final class MapRenderer {
    public static final MapRenderer INSTANCE = new MapRenderer();
    private static final int MAX_IN_FLIGHT = 8;
    private static final int UPLOADS_PER_FRAME = 4;

    // Vanilla's untextured GUI pipeline (position + color), plus depth testing and no culling.
    private static RenderPipeline pipeline;

    private record Key(int x, int z, int step) {
    }

    private static final class Tile {
        GpuBuffer buffer;
        int quads;
        int minY;
        int maxY;
        boolean stale;

        long bytes() {
            return quads * 4L * TileMesher.STRIDE;
        }
    }

    private record Built(int generation, Key key, TileMesher.Mesh mesh) {
    }

    private record Draw(Tile tile, GpuBufferSlice transform) {
    }

    private final Map<Key, Tile> tiles = new LinkedHashMap<>(64, 0.75f, true);
    private final Set<Key> inFlight = new HashSet<>();
    /** Invalidated while being meshed: rebuild once more after upload. */
    private final Set<Key> outdated = new HashSet<>();
    private final ConcurrentLinkedQueue<Built> built = new ConcurrentLinkedQueue<>();
    private final ExecutorService workers = Executors.newFixedThreadPool(
            Math.max(1, Runtime.getRuntime().availableProcessors() / 4), task -> {
                Thread thread = new Thread(task, "keep3dmap-mesher");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY + 1);
                return thread;
            });
    private ProjectionMatrixBuffer projectionBuffer;
    private long bytes;
    private int generation;

    private static RenderPipeline pipeline() {
        if (pipeline == null) {
            pipeline = RenderPipelines.gui(new RenderPipelines.GuiParameters(GuiRenderPipelineVariant.DEFAULT))
                    .toBuilder()
                    .withLocation(Identifier.fromNamespaceAndPath(Keep3DMap.MODID, "pipeline/terrain"))
                    .withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_COLOR))
                    .withDepthStencilState(DepthStencilState.DEFAULT)
                    .withCull(false)
                    .build();
        }
        return pipeline;
    }

    static void registerPipelines(RegisterRenderPipelinesEvent event) {
        event.registerStaticPipeline(pipeline(), RenderPassLayouts.COLOR_DEPTH);
    }

    public void clear() {
        generation++;
        tiles.values().forEach(t -> {
            if (t.buffer != null) {
                t.buffer.close();
            }
        });
        tiles.clear();
        inFlight.clear();
        outdated.clear();
        bytes = 0;
    }

    void render(MapSession session, MapCamera camera, int width, int height,
            GpuTextureView color, GpuTextureView depth) {
        upload();
        for (var iterator = session.invalid.iterator(); iterator.hasNext(); ) {
            var pos = iterator.next();
            iterator.remove();
            tiles.forEach((key, tile) -> {
                if (key.x == pos.x() && key.z == pos.z()) {
                    tile.stale = true;
                }
            });
            for (Key key : inFlight) {
                if (key.x == pos.x() && key.z == pos.z()) {
                    outdated.add(key);
                }
            }
        }

        boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        Matrix4f projection = camera.projection((float) width / height, zeroToOne);
        Matrix4f view = camera.view();
        FrustumIntersection frustum = new FrustumIntersection(new Matrix4f(projection).mul(view), false);

        List<Draw> draws = new ArrayList<>();
        int maxQuads = 0;
        for (Key key : visible(camera, (float) width / height)) {
            float originX = key.x * TileMesher.TILE - camera.focusX;
            float originZ = key.z * TileMesher.TILE - camera.focusZ;
            float minX = originX;
            float minZ = originZ;
            // The view matrix is relative to the focus point, which avoids float jitter far from spawn.
            if (!frustum.testAab(minX, -64 - camera.focusY, minZ,
                    minX + TileMesher.TILE, 384 - camera.focusY, minZ + TileMesher.TILE)) {
                continue;
            }
            Tile tile = tiles.get(key);
            if (tile == null || tile.stale) {
                request(session, key);
            }
            if (tile == null) {
                tile = fallback(key);
            }
            if (tile == null || tile.quads == 0) {
                continue;
            }
            maxQuads = Math.max(maxQuads, tile.quads);
            Matrix4f modelView = new Matrix4f(view).translate(originX, -camera.focusY, originZ);
            draws.add(new Draw(tile, RenderSystem.getDynamicUniforms().writeTransform(modelView)));
        }

        if (projectionBuffer == null) {
            projectionBuffer = new ProjectionMatrixBuffer("keep3dmap projection");
        }
        RenderSystem.backupProjectionMatrix();
        RenderSystem.setProjectionMatrix(projectionBuffer.getBuffer(projection), ProjectionType.PERSPECTIVE);

        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = maxQuads == 0 ? null : indices.getBuffer(maxQuads * 6);
        // Reversed depth: the far plane is cleared to 0.
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "keep3dmap", RenderPassLayouts.COLOR_DEPTH, color,
                Optional.of(new Vector4f(0.05f, 0.06f, 0.08f, 1f)), depth, OptionalDouble.of(0.0))) {
            if (indexBuffer != null) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline(), pass.activeSubpass()));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setIndexBuffer(indexBuffer, indices.type());
                for (Draw draw : draws) {
                    pass.setVertexBuffer(0, draw.tile.buffer.slice());
                    pass.setUniform("DynamicTransforms", draw.transform);
                    pass.drawIndexed(draw.tile.quads * 6, 1, 0, 0, 0);
                }
            }
        }
        RenderSystem.restoreProjectionMatrix();
        evict(draws);
    }

    private List<Key> visible(MapCamera camera, float aspect) {
        float radius = camera.halfHeight * Math.max(aspect, 1f) * (camera.pitch < 70 ? 2.2f : 1.15f);
        int step = radius < 450 ? 1 : radius < 900 ? 2 : radius < 1800 ? 4 : 8;
        step = switch (MapConfig.QUALITY.get()) {
            case LOW -> Math.min(8, step * 2);
            case MEDIUM -> step;
            case HIGH -> Math.max(1, step / 2);
        };
        radius = Math.min(radius, 3000);
        int minX = Math.floorDiv((int) (camera.focusX - radius), TileMesher.TILE);
        int maxX = Math.floorDiv((int) (camera.focusX + radius), TileMesher.TILE);
        int minZ = Math.floorDiv((int) (camera.focusZ - radius), TileMesher.TILE);
        int maxZ = Math.floorDiv((int) (camera.focusZ + radius), TileMesher.TILE);
        List<Key> keys = new ArrayList<>();
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                keys.add(new Key(x, z, step));
            }
        }
        keys.sort(Comparator.comparingDouble(k -> Math.hypot(
                (k.x + 0.5) * TileMesher.TILE - camera.focusX, (k.z + 0.5) * TileMesher.TILE - camera.focusZ)));
        return keys;
    }

    /** While a level of detail is being built, show whichever one already exists. */
    private Tile fallback(Key key) {
        for (int step = 1; step <= 8; step *= 2) {
            Tile tile = tiles.get(new Key(key.x, key.z, step));
            if (tile != null) {
                return tile;
            }
        }
        return null;
    }

    private void request(MapSession session, Key key) {
        if (inFlight.size() >= MAX_IN_FLIGHT || inFlight.contains(key)) {
            return;
        }
        session.require(new MapSession.TilePos(key.x, key.z));
        inFlight.add(key);
        int current = generation;
        workers.execute(() -> {
            TileMesher.Mesh mesh = null;
            try {
                mesh = new TileMesher(session, BlockColors::color).build(key.x, key.z, key.step);
            } catch (RuntimeException e) {
                Keep3DMap.LOGGER.error("Could not mesh tile {}", key, e);
            }
            built.add(new Built(current, key, mesh));
        });
    }

    private void upload() {
        for (int i = 0; i < UPLOADS_PER_FRAME; i++) {
            Built next = built.poll();
            if (next == null) {
                return;
            }
            if (next.generation != generation) {
                continue;
            }
            inFlight.remove(next.key);
            if (next.mesh == null) {
                continue;
            }
            Tile tile = tiles.computeIfAbsent(next.key, k -> new Tile());
            tile.stale = outdated.remove(next.key);
            if (tile.buffer != null) {
                bytes -= tile.bytes();
                tile.buffer.close();
                tile.buffer = null;
            }
            ByteBuffer vertices = next.mesh.vertices();
            tile.quads = next.mesh.quads();
            tile.minY = next.mesh.minY();
            tile.maxY = next.mesh.maxY();
            if (tile.quads > 0) {
                tile.buffer = RenderSystem.getDevice().createBuffer(() -> "keep3dmap tile",
                        GpuBuffer.USAGE_VERTEX, vertices);
                bytes += tile.bytes();
            }
        }
    }

    /** Drops least recently used tiles above the VRAM limit, never the ones just drawn. */
    private void evict(List<Draw> drawn) {
        long limit = MapConfig.VRAM_MB.get() * 1024L * 1024L;
        Set<Tile> inUse = new HashSet<>();
        drawn.forEach(d -> inUse.add(d.tile));
        Map<Key, Tile> removed = new HashMap<>();
        for (var entry : tiles.entrySet()) {
            if (bytes <= limit) {
                break;
            }
            Tile tile = entry.getValue();
            if (!inUse.contains(tile)) {
                removed.put(entry.getKey(), tile);
                bytes -= tile.bytes();
            }
        }
        removed.forEach((key, tile) -> {
            tiles.remove(key);
            if (tile.buffer != null) {
                tile.buffer.close();
            }
        });
    }
}
