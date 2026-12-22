package net.haraldkreuzer.jslimserver;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** FLAC files built by a test: metadata blocks and some audio bytes nobody decodes */
public final class TestFlac {

    private TestFlac() {
    }

    /** "fLaC", the metadata blocks and 10000 audio bytes */
    public static byte[] file(byte[]... blocks) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("fLaC".getBytes(StandardCharsets.US_ASCII));
        for (byte[] block : blocks) out.writeBytes(block);
        out.writeBytes(new byte[10000]);
        return out.toByteArray();
    }

    /** A metadata block: header with the last flag, type and length */
    public static byte[] block(int type, boolean last, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(4 + data.length);
        b.put((byte) ((last ? 0x80 : 0) | type));
        b.put((byte) (data.length >> 16)).put((byte) (data.length >> 8)).put((byte) data.length);
        b.put(data);
        return b.array();
    }

    /** STREAMINFO: 44.1 kHz, 2 channels, 16 bits, the samples */
    public static byte[] streaminfo(long samples) {
        ByteBuffer b = ByteBuffer.allocate(34);
        b.putShort((short) 4096).putShort((short) 4096);
        b.put(new byte[6]);
        long bits = ((long) 44100 << 44) | ((long) (2 - 1) << 41) | ((long) (16 - 1) << 36) | samples;
        b.putLong(bits);
        b.put(new byte[16]);
        return b.array();
    }

    public static byte[] comments(String... comments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] vendor = "test".getBytes(StandardCharsets.UTF_8);
        out.writeBytes(le32(vendor.length));
        out.writeBytes(vendor);
        out.writeBytes(le32(comments.length));
        for (String c : comments) {
            byte[] bytes = c.getBytes(StandardCharsets.UTF_8);
            out.writeBytes(le32(bytes.length));
            out.writeBytes(bytes);
        }
        return out.toByteArray();
    }

    public static byte[] picture(int type, int length) {
        byte[] mime = "image/jpeg".getBytes(StandardCharsets.US_ASCII);
        ByteBuffer b = ByteBuffer.allocate(32 + mime.length + length);
        b.putInt(type).putInt(mime.length).put(mime).putInt(0).putInt(1).putInt(1).putInt(24).putInt(0).putInt(length);
        b.put(new byte[length]);
        return b.array();
    }

    private static byte[] le32(int v) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array();
    }
}
