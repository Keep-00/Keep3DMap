package org.keep3dmap.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** Reads and writes .k3r files: header plus a deflated body (the zlib stream carries its own checksum). */
public final class RegionCodec {
    private static final int MAGIC = 0x4B334D52; // "K3MR"
    private static final int VERSION = 1;

    private RegionCodec() {
    }

    public static void write(RegionData region, Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (OutputStream raw = new BufferedOutputStream(Files.newOutputStream(temp))) {
            DataOutputStream header = new DataOutputStream(raw);
            header.writeInt(MAGIC);
            header.writeInt(VERSION);
            header.flush();
            Deflater deflater = new Deflater(Deflater.BEST_SPEED);
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(raw, deflater)))) {
                writeBody(region, out);
            } finally {
                deflater.end();
            }
        }
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void writeBody(RegionData region, DataOutputStream out) throws IOException {
        // Chunks are collected first: every index they use is then guaranteed to be in the palette.
        List<ChunkColumns> chunks = new ArrayList<>();
        for (int z = 0; z < RegionData.CHUNKS; z++) {
            for (int x = 0; x < RegionData.CHUNKS; x++) {
                chunks.add(region.chunk(x, z));
            }
        }
        List<PaletteEntry> palette = region.paletteSnapshot();
        out.writeInt(palette.size());
        for (PaletteEntry entry : palette) {
            out.writeUTF(entry.block());
            out.writeInt(entry.mapColor());
            out.writeInt(entry.tint());
        }
        for (ChunkColumns c : chunks) {
            out.writeBoolean(c != null);
            if (c == null) {
                continue;
            }
            for (int i = 0; i < ChunkColumns.COLUMNS; i++) {
                out.writeByte(c.count(i));
            }
            int previous = 0;
            for (int i = 0; i < c.size(); i++) {
                out.writeShort(c.top[i] - previous);
                previous = c.top[i];
                out.writeShort(c.top[i] - c.bottom[i]);
                out.writeInt(c.state[i]);
                out.writeBoolean(c.ground[i]);
            }
        }
    }

    public static RegionData read(Path file) throws IOException {
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(file))) {
            DataInputStream header = new DataInputStream(raw);
            if (header.readInt() != MAGIC) {
                throw new IOException("Not a Keep3D region: " + file);
            }
            int version = header.readInt();
            if (version != VERSION) {
                throw new IOException("Unsupported region version " + version);
            }
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(raw)))) {
                return readBody(in);
            }
        }
    }

    private static RegionData readBody(DataInputStream in) throws IOException {
        RegionData region = new RegionData();
        int paletteSize = in.readInt();
        if (paletteSize < 0 || paletteSize > 1 << 20) {
            throw new IOException("Bad palette size " + paletteSize);
        }
        int[] mapping = new int[paletteSize];
        for (int i = 0; i < paletteSize; i++) {
            mapping[i] = region.paletteIndex(new PaletteEntry(in.readUTF(), in.readInt(), in.readInt()));
        }
        for (int z = 0; z < RegionData.CHUNKS; z++) {
            for (int x = 0; x < RegionData.CHUNKS; x++) {
                if (!in.readBoolean()) {
                    continue;
                }
                int[] counts = new int[ChunkColumns.COLUMNS];
                for (int i = 0; i < counts.length; i++) {
                    counts[i] = in.readUnsignedByte();
                    if (counts[i] > ChunkColumns.MAX_SEGMENTS) {
                        throw new IOException("Bad segment count");
                    }
                }
                ChunkColumns.Builder builder = new ChunkColumns.Builder();
                int previous = 0;
                for (int count : counts) {
                    for (int s = 0; s < count; s++) {
                        int top = (short) (previous + in.readShort());
                        previous = top;
                        int height = in.readShort();
                        int state = in.readInt();
                        if (state < 0 || state >= paletteSize) {
                            throw new IOException("Bad palette index " + state);
                        }
                        builder.add(top, top - height, mapping[state], in.readBoolean());
                    }
                    builder.endColumn();
                }
                region.put(x, z, builder.build());
            }
        }
        return region;
    }
}
