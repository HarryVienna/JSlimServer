package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;

/** Decodes the payload of a player's frame (Perl: the unpack patterns of the Slimproto.pm handlers). */
public final class FrameDecoder {

    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private FrameDecoder() {
    }

    public static ClientFrame decode(String op, byte[] data) {
        ByteBuffer b = ByteBuffer.wrap(data);
        return switch (op) {
            case "HELO" -> helo(b);
            case "STAT" -> data.length < 4 ? new ClientFrame.Malformed(op, data.length) : stat(b);
            // Perl: unpack 'NCCH8' — time, code format, number of bits, code
            case "IR  " -> data.length != 10 ? new ClientFrame.Malformed(op, data.length)
                    : new ClientFrame.Ir(u32(b), hex(skip(b, 2), 4));
            case "BUTN" -> data.length != 8 ? new ClientFrame.Malformed(op, data.length)
                    : new ClientFrame.Button(u32(b), hex(b, 4));
            case "KNOB" -> data.length != 9 ? new ClientFrame.Malformed(op, data.length) : knob(b);
            case "DSCO" -> new ClientFrame.Disconnect(data.length > 0 ? data[0] & 0xFF : 0);
            case "LIOS" -> data.length < 2 ? new ClientFrame.Malformed(op, data.length)
                    : new ClientFrame.LineInOut(u16(b));
            case "RESP" -> new ClientFrame.HttpResponse(data);
            case "ANIC" -> new ClientFrame.AnimationComplete(data);
            case "UREQ" -> new ClientFrame.UpdateRequest();
            case "SETD" -> data.length < 1 ? new ClientFrame.Malformed(op, data.length)
                    : new ClientFrame.Setd(data[0] & 0xFF, Arrays.copyOfRange(data, 1, data.length));
            default -> new ClientFrame.Unhandled(op, data);
        };
    }

    /** Perl: unpack "CCH2H2H2H2H2H2H32nNNA2" (36 bytes with uuid, 20 without), capabilities after byte 36 */
    private static ClientFrame helo(ByteBuffer b) {
        int length = b.remaining();
        if (length < 10) return new ClientFrame.Malformed("HELO", length);

        int deviceId = u8(b);
        int revision = u8(b);
        byte[] macBytes = new byte[6];
        b.get(macBytes);
        // the boundary where a player id comes from: six bytes are always a valid one
        PlayerId id = PlayerId.of(HexFormat.ofDelimiter(":").formatHex(macBytes));
        String uuid = length >= 36 ? hex(b, 16).toLowerCase(Locale.ROOT) : null;
        int wlan = b.remaining() >= 2 ? u16(b) : 0;
        long bytesReceived = b.remaining() >= 8 ? (u32(b) << 32) + u32(b) : 0;
        String lang = b.remaining() >= 2 ? ascii(b, 2).strip() : "";
        String capabilities = length > 36 ? ascii(b, b.remaining()).replaceAll("[\\s\\x00]+$", "") : "";

        return new ClientFrame.Helo(deviceId, revision, id, uuid, (wlan & 0x8000) != 0, (wlan & 0x4000) != 0,
                wlan & 0x3FFF, bytesReceived, lang, capabilities);
    }

    /** Perl: unpack 'a4CCCNNNNnNNNNnNNn' */
    private static ClientFrame stat(ByteBuffer b) {
        int length = b.remaining();
        String event = ascii(b, 4);
        int numCrlf = b.remaining() >= 1 ? u8(b) : 0;
        int masInitialized = b.remaining() >= 1 ? u8(b) : 0;
        int masMode = b.remaining() >= 1 ? u8(b) : 0;
        long fullnessA = n(b);
        long fullnessB = n(b);
        long bytesReceived = (n(b) << 32) + n(b);
        int signal = s(b);
        long jiffies = n(b);
        long outputBufferSize = n(b);
        long outputBufferFullness = n(b);
        long elapsedSeconds = n(b);
        int voltage = s(b);
        long elapsedMs = n(b);
        long serverTimestamp = n(b);
        int errorCode = s(b);
        return new ClientFrame.Stat(event, numCrlf, masInitialized, masMode, fullnessA, fullnessB, bytesReceived,
                signal, jiffies, outputBufferSize, outputBufferFullness, elapsedSeconds, voltage, elapsedMs,
                serverTimestamp, errorCode, length);
    }

    /** Perl: unpack('NNC') — the position is a sign and 31 bits */
    private static ClientFrame knob(ByteBuffer b) {
        long time = u32(b);
        long raw = u32(b);
        int position = (raw & 0x80000000L) != 0 ? -(int) (raw & 0x7FFFFFFFL) : (int) raw;
        return new ClientFrame.Knob(time, position, u8(b));
    }

    private static ByteBuffer skip(ByteBuffer b, int n) {
        b.position(b.position() + n);
        return b;
    }

    private static int u8(ByteBuffer b) {
        return b.get() & 0xFF;
    }

    private static int u16(ByteBuffer b) {
        return b.getShort() & 0xFFFF;
    }

    private static long u32(ByteBuffer b) {
        return b.getInt() & 0xFFFFFFFFL;
    }

    /** An N field, 0 if the frame ends before it */
    private static long n(ByteBuffer b) {
        return b.remaining() >= 4 ? u32(b) : 0;
    }

    /** An n field, 0 if the frame ends before it */
    private static int s(ByteBuffer b) {
        return b.remaining() >= 2 ? u16(b) : 0;
    }

    private static String hex(ByteBuffer b, int bytes) {
        byte[] raw = new byte[bytes];
        b.get(raw);
        return HEX.formatHex(raw);
    }

    private static String ascii(ByteBuffer b, int bytes) {
        byte[] raw = new byte[bytes];
        b.get(raw);
        return new String(raw, StandardCharsets.US_ASCII);
    }
}
