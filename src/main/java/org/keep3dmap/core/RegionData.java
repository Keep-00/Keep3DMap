package org.keep3dmap.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** 32 x 32 chunks. Safe to write from one thread while others read. */
public final class RegionData {
    public static final int CHUNKS = 32;
    public static final int BLOCKS = CHUNKS * 16;

    private final AtomicReferenceArray<ChunkColumns> chunks = new AtomicReferenceArray<>(CHUNKS * CHUNKS);
    private final List<PaletteEntry> palette = new ArrayList<>();
    private final Map<PaletteEntry, Integer> paletteIds = new HashMap<>();

    public synchronized int paletteIndex(PaletteEntry entry) {
        Integer id = paletteIds.get(entry);
        if (id == null) {
            id = palette.size();
            palette.add(entry);
            paletteIds.put(entry, id);
        }
        return id;
    }

    public synchronized PaletteEntry paletteEntry(int index) {
        return palette.get(index);
    }

    public synchronized List<PaletteEntry> paletteSnapshot() {
        return List.copyOf(palette);
    }

    public ChunkColumns chunk(int localX, int localZ) {
        return chunks.get(localZ * CHUNKS + localX);
    }

    /** @return true when the stored content changed */
    public boolean put(int localX, int localZ, ChunkColumns columns) {
        ChunkColumns old = chunks.getAndSet(localZ * CHUNKS + localX, columns);
        return !columns.equals(old);
    }

    /** Merges data read from disk without overwriting anything captured meanwhile. */
    public void mergeMissing(RegionData loaded) {
        List<PaletteEntry> entries = loaded.paletteSnapshot();
        int[] mapping = new int[entries.size()];
        for (int i = 0; i < mapping.length; i++) {
            mapping[i] = paletteIndex(entries.get(i));
        }
        for (int i = 0; i < chunks.length(); i++) {
            ChunkColumns columns = loaded.chunks.get(i);
            if (columns != null) {
                chunks.compareAndSet(i, null, columns.remap(mapping));
            }
        }
    }
}
