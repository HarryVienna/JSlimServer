package net.haraldkreuzer.jslimserver;

import net.haraldkreuzer.jslimserver.core.player.DeviceConnection;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;

import java.net.InetSocketAddress;
import java.util.function.Consumer;

/** The connection of a device in a test: open, on the local address; the frames sent to it go to the test */
public final class TestDevice implements DeviceConnection {

    private final Consumer<DeviceFrame> frames;
    private volatile boolean open = true;

    private TestDevice(Consumer<DeviceFrame> frames) {
        this.frames = frames;
    }

    /** A device whose frames go to the test */
    public static TestDevice to(Consumer<DeviceFrame> frames) {
        return new TestDevice(frames);
    }

    /** A device whose frames are of no interest */
    public static TestDevice silent() {
        return new TestDevice(frame -> { });
    }

    /** The device goes away: frames are no longer taken */
    public void close() {
        open = false;
    }

    /** The device is there again (as after a reconnect on the same connection) */
    public void open() {
        open = true;
    }

    @Override
    public void send(String op, byte[] payload) {
        if (open) frames.accept(new DeviceFrame(op, payload));
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public InetSocketAddress remoteAddress() {
        return new InetSocketAddress("127.0.0.1", 3483);
    }

    @Override
    public long queuedBytes() {
        return 0;
    }
}
