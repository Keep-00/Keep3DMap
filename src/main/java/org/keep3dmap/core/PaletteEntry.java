package org.keep3dmap.core;

/** Block stored by name. Colors are 0xRRGGBB; tint is {@link #NO_TINT} when the block is not tinted. */
public record PaletteEntry(String block, int mapColor, int tint) {
    public static final int NO_TINT = -1;

    public PaletteEntry(String block, int mapColor) {
        this(block, mapColor, NO_TINT);
    }
}
