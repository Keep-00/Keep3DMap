package org.keep3dmap.client;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.imageio.ImageIO;

import org.keep3dmap.core.PaletteEntry;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;

/** Average color of a block's top texture (by naming convention), falling back to its map color. */
public final class BlockColors {
    private static final int NONE = -1;
    private static final List<String> SHAPES = List.of("_stairs", "_slab", "_wall", "_fence_gate", "_fence", "_carpet");
    private static final Map<String, Integer> TEXTURES = new ConcurrentHashMap<>();

    private BlockColors() {
    }

    public static void clear() {
        TEXTURES.clear();
    }

    public static int color(PaletteEntry entry) {
        int base = TEXTURES.computeIfAbsent(entry.block(), BlockColors::average);
        if (entry.tint() == PaletteEntry.NO_TINT) {
            return base == NONE ? entry.mapColor() : base;
        }
        // Tinted textures are grayscale, so the tint is multiplied by their brightness.
        return base == NONE ? entry.tint() : multiply(base, entry.tint());
    }

    private static int multiply(int a, int b) {
        int r = ((a >> 16) & 255) * ((b >> 16) & 255) / 255;
        int g = ((a >> 8) & 255) * ((b >> 8) & 255) / 255;
        int bl = (a & 255) * (b & 255) / 255;
        return r << 16 | g << 8 | bl;
    }

    private static int average(String block) {
        int colon = block.indexOf(':');
        String namespace = block.substring(0, colon);
        String path = block.substring(colon + 1);
        String base = path;
        for (String shape : SHAPES) {
            if (base.endsWith(shape)) {
                base = base.substring(0, base.length() - shape.length());
                break;
            }
        }
        for (String name : List.of(path + "_top", path, path + "_still", base, base + "s", base + "_planks", base + "_wool")) {
            Identifier id = Identifier.fromNamespaceAndPath(namespace, "textures/block/" + name + ".png");
            Resource resource = Minecraft.getInstance().getResourceManager().getResource(id).orElse(null);
            if (resource == null) {
                continue;
            }
            try (InputStream in = resource.open()) {
                int color = average(ImageIO.read(in));
                if (color != NONE) {
                    return color;
                }
            } catch (IOException e) {
                return NONE;
            }
        }
        return NONE;
    }

    private static int average(BufferedImage image) {
        if (image == null) {
            return NONE;
        }
        long r = 0;
        long g = 0;
        long b = 0;
        long n = 0;
        // Animated textures are vertical strips; the first frame is enough.
        int size = Math.min(image.getWidth(), image.getHeight());
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int argb = image.getRGB(x, y);
                if ((argb >>> 24) < 128) {
                    continue;
                }
                r += (argb >> 16) & 255;
                g += (argb >> 8) & 255;
                b += argb & 255;
                n++;
            }
        }
        return n == 0 ? NONE : (int) (r / n << 16 | g / n << 8 | b / n);
    }
}
