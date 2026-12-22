package net.haraldkreuzer.jslimserver.core.streaming;

import java.io.InputStream;

/** The same bytes again and again, without end (a looping sound, {@link RemoteStream#looped()}) */
final class LoopingInputStream extends InputStream {

    private final byte[] data;
    private int position;

    LoopingInputStream(byte[] data) {
        if (data.length == 0) throw new IllegalArgumentException("nothing to loop");
        this.data = data;
    }

    @Override
    public int read() {
        int b = data[position] & 0xff;
        position = (position + 1) % data.length;
        return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) {
        if (length == 0) return 0;
        int n = Math.min(length, data.length - position);
        System.arraycopy(data, position, buffer, offset, n);
        position = (position + n) % data.length;
        return n;
    }
}
