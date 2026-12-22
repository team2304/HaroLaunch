package com.harolaunch.support;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds ordinary archives, and the unusual ones real tools produce but {@link ZipOutputStream} cannot write. */
public final class Zips {
    private Zips() {}

    public static byte[] of(String... pathsAndTexts) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (int i = 0; i < pathsAndTexts.length; i += 2) files.put(pathsAndTexts[i], pathsAndTexts[i + 1].getBytes(StandardCharsets.UTF_8));
        return of(files);
    }

    public static byte[] of(Map<String, byte[]> files) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                out.putNextEntry(new ZipEntry(file.getKey()));
                out.write(file.getValue());
                out.closeEntry();
            }
        } catch (java.io.IOException exception) { throw new java.io.UncheckedIOException(exception); }
        return bytes.toByteArray();
    }

    /** Writes headers by hand, so names, sizes and compressed data can be anything. */
    public static final class Raw {
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private final ByteArrayOutputStream directory = new ByteArrayOutputStream();
        private int entries;

        /** A stored entry whose sizes follow the data, as streaming tools write them. */
        public Raw storedWithDescriptor(String name, String text) {
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            return add(name.getBytes(StandardCharsets.UTF_8), 0, data, crc(data), data.length, true, 0);
        }

        public Raw stored(byte[] name, String text) {
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            return add(name, 0, data, crc(data), data.length, false, 0);
        }

        /** Claims to be deflated, but the data is not a valid deflate stream: reading it fails. */
        public Raw unreadable(String name) {
            return add(name.getBytes(StandardCharsets.UTF_8), 8, new byte[]{(byte) 0xff, (byte) 0xff, 0x13, 0x37}, 0, 4, false, 0);
        }

        /** {@code megabytes} of zeros, packed to almost nothing, that claim to be a single byte. */
        public Raw bomb(String name, int megabytes) {
            CRC32 crc = new CRC32();
            byte[] zeros = new byte[1 << 20];
            ByteArrayOutputStream packed = new ByteArrayOutputStream();
            try (DeflaterOutputStream out = new DeflaterOutputStream(packed, new Deflater(Deflater.BEST_SPEED, true), 1 << 16)) {
                for (int i = 0; i < megabytes; i++) { out.write(zeros); crc.update(zeros); }
            } catch (java.io.IOException exception) { throw new java.io.UncheckedIOException(exception); }
            return add(name.getBytes(StandardCharsets.UTF_8), 8, packed.toByteArray(), crc.getValue(), 1, false, 0);
        }

        /** Deflated data that announces it will unpack to {@code megabytes}. */
        public Raw claiming(String name, int megabytes) {
            return add(name.getBytes(StandardCharsets.UTF_8), 8, new byte[]{3, 0}, 0, megabytes << 20, false, 0);
        }

        public Raw encrypted(String name) {
            return add(name.getBytes(StandardCharsets.UTF_8), 0, new byte[13], 0, 1, false, 1);
        }

        private Raw add(byte[] name, int method, byte[] data, long crc, int size, boolean descriptor, int flags) {
            int offset = body.size();
            int allFlags = flags | (descriptor ? 8 : 0);
            body.writeBytes(header(30).putInt(0x04034b50).putShort((short) 20).putShort((short) allFlags).putShort((short) method)
                    .putShort((short) 0).putShort((short) 33).putInt(descriptor ? 0 : (int) crc).putInt(descriptor ? 0 : data.length)
                    .putInt(descriptor ? 0 : size).putShort((short) name.length).putShort((short) 0).array());
            body.writeBytes(name);
            body.writeBytes(data);
            if (descriptor) body.writeBytes(header(16).putInt(0x08074b50).putInt((int) crc).putInt(data.length).putInt(size).array());
            directory.writeBytes(header(46).putInt(0x02014b50).putShort((short) 20).putShort((short) 20).putShort((short) allFlags)
                    .putShort((short) method).putShort((short) 0).putShort((short) 33).putInt((int) crc).putInt(data.length).putInt(size)
                    .putShort((short) name.length).putShort((short) 0).putShort((short) 0).putShort((short) 0).putShort((short) 0)
                    .putInt(0).putInt(offset).array());
            directory.writeBytes(name);
            entries++;
            return this;
        }

        public byte[] build() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.writeBytes(body.toByteArray());
            out.writeBytes(directory.toByteArray());
            out.writeBytes(header(22).putInt(0x06054b50).putInt(0).putShort((short) entries).putShort((short) entries)
                    .putInt(directory.size()).putInt(body.size()).putShort((short) 0).array());
            return out.toByteArray();
        }

        private static ByteBuffer header(int size) { return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN); }

        private static long crc(byte[] data) { CRC32 crc = new CRC32(); crc.update(data); return crc.getValue(); }
    }
}
