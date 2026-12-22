package org.keep3dmap.client;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class MapConfig {
    public enum Quality {
        LOW, MEDIUM, HIGH
    }

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue CAPTURE_RADIUS;
    public static final ModConfigSpec.DoubleValue CAPTURE_BUDGET_MS;
    public static final ModConfigSpec.IntValue VRAM_MB;
    public static final ModConfigSpec.EnumValue<Quality> QUALITY;
    public static final ModConfigSpec.DoubleValue ROTATE_SENSITIVITY;
    public static final ModConfigSpec.DoubleValue ZOOM_SENSITIVITY;
    public static final ModConfigSpec.IntValue FLUSH_SECONDS;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        CAPTURE_RADIUS = b.defineInRange("captureRadius", 8, 2, 32);
        CAPTURE_BUDGET_MS = b.defineInRange("captureBudgetMs", 1.0, 0.25, 4.0);
        VRAM_MB = b.defineInRange("vramLimitMb", 192, 64, 1024);
        QUALITY = b.defineEnum("meshQuality", Quality.MEDIUM);
        ROTATE_SENSITIVITY = b.defineInRange("rotateSensitivity", 1.0, 0.1, 3.0);
        ZOOM_SENSITIVITY = b.defineInRange("zoomSensitivity", 1.0, 0.1, 3.0);
        FLUSH_SECONDS = b.defineInRange("flushSeconds", 30, 5, 300);
        SPEC = b.build();
    }

    private MapConfig() {
    }
}
