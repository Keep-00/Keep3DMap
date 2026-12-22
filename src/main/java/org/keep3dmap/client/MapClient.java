package org.keep3dmap.client;

import java.nio.file.Path;

import org.keep3dmap.Keep3DMap;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterPictureInPictureRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;

/** Owns the current session and wires events. Everything here runs on the client thread. */
public final class MapClient {
    private static final int BAND = 40;
    private static final int BAND_MARGIN = 6;

    private static final KeyMapping.Category CATEGORY =
            new KeyMapping.Category(Identifier.fromNamespaceAndPath(Keep3DMap.MODID, "keys"));
    public static final KeyMapping OPEN_MAP = new KeyMapping("key.keep3dmap.open",
            InputConstants.Type.KEYBOARD, InputConstants.KEY_M, CATEGORY);

    private static MapSession session;
    private static ChunkCapture capture;
    private static ClientLevel sessionLevel;
    private static int band;
    private static int ticks;

    private MapClient() {
    }

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, MapConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);

        modBus.addListener((RegisterKeyMappingsEvent event) -> {
            event.registerCategory(CATEGORY);
            event.register(OPEN_MAP);
        });
        modBus.addListener((RegisterRenderPipelinesEvent event) -> MapRenderer.registerPipelines(event));
        modBus.addListener((RegisterPictureInPictureRenderersEvent event) ->
                event.register(MapPipRenderer.State.class, MapPipRenderer::new));

        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> tick());
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
            if (capture != null && event.getLevel() == sessionLevel) {
                capture.loaded(event.getChunk().getPos());
            }
        });
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Unload event) -> {
            var player = Minecraft.getInstance().player;
            if (session != null && player != null && event.getLevel() == sessionLevel
                    && event.getChunk() instanceof LevelChunk chunk) {
                capture.unloading(session, sessionLevel, chunk, player.getBlockY());
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> close());
    }

    public static MapSession session() {
        return session;
    }

    /** Called by the mixin for every block change in a client chunk. */
    public static void blockChanged(ClientLevel level, ChunkPos pos) {
        if (capture != null && level == sessionLevel && Minecraft.getInstance().isSameThread()) {
            capture.changed(pos);
        }
    }

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            close();
            return;
        }
        int y = mc.player.getBlockY();
        boolean ceiling = level.dimensionType().hasCeiling();
        boolean leftBand = ceiling && (y < band * BAND - BAND_MARGIN || y >= (band + 1) * BAND + BAND_MARGIN);
        if (session == null || level != sessionLevel || leftBand) {
            close();
            band = Math.floorDiv(y, BAND);
            session = new MapSession(directory(mc, level, ceiling));
            capture = new ChunkCapture();
            sessionLevel = level;
        }
        capture.tick(session, level, mc.player.blockPosition());
        if (++ticks % (MapConfig.FLUSH_SECONDS.get() * 20) == 0) {
            session.flush();
        }
        while (OPEN_MAP.consumeClick()) {
            if (mc.gui.screen() == null) {
                mc.gui.setScreen(new MapScreen());
            }
        }
    }

    private static void close() {
        if (session != null) {
            MapRenderer.INSTANCE.clear();
            session.close();
            session = null;
            capture = null;
            sessionLevel = null;
            BlockColors.clear();
        }
    }

    private static Path directory(Minecraft mc, ClientLevel level, boolean ceiling) {
        String world;
        if (mc.hasSingleplayerServer()) {
            Path save = mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            world = "sp/" + save.getFileName();
        } else {
            var server = mc.getCurrentServer();
            String ip = server == null ? "unknown" : server.ip;
            world = "mp/" + safe(ip) + "_" + Integer.toHexString(ip.hashCode());
        }
        var dimension = level.dimension().identifier();
        Path path = FMLPaths.GAMEDIR.get().resolve("keep3dmap").resolve(world)
                .resolve(safe(dimension.getNamespace())).resolve(safe(dimension.getPath()));
        return ceiling ? path.resolve("y" + band) : path;
    }

    private static String safe(String text) {
        return text.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
