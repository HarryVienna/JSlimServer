package net.haraldkreuzer.jslimserver.core.slimproto;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The server with real sockets on a free port: HELO first, every frame in order to the listener, one close. */
class SlimProtoServerTest {

    private final SlimProtoServer server = new SlimProtoServer();
    private final BlockingQueue<String> events = new LinkedBlockingQueue<>();
    private volatile Connection connection;

    @BeforeEach
    void start() throws IOException {
        // all addresses, any free port
        server.start(null, 0, new SlimProtoListener() {
            @Override
            public void frameReceived(Connection c, ClientFrame frame) {
                connection = c;
                events.add(frame.op() + " " + c.playerId());
            }

            @Override
            public void connectionClosed(Connection c) {
                events.add("closed " + c.playerId());
            }
        });
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void framesOfAPlayerArriveInOrder() throws Exception {
        try (Socket player = new Socket("localhost", server.port())) {
            DataOutputStream out = new DataOutputStream(player.getOutputStream());
            frame(out, "HELO", helo());
            frame(out, "IR  ", ByteBuffer.allocate(10).putInt(1).putShort((short) 32).putInt(0x7689807F).array());
            // a frame split over two writes
            byte[] stat = new byte[53];
            System.arraycopy("STMt".getBytes(StandardCharsets.US_ASCII), 0, stat, 0, 4);
            out.write("STAT".getBytes(StandardCharsets.US_ASCII));
            out.writeInt(stat.length);
            out.write(stat, 0, 10);
            out.flush();
            out.write(stat, 10, 43);
            out.flush();

            assertThat(next()).isEqualTo("HELO 00:04:20:2b:05:91");
            assertThat(next()).isEqualTo("IR   00:04:20:2b:05:91");
            assertThat(next()).isEqualTo("STAT 00:04:20:2b:05:91");
        }
        assertThat(next()).isEqualTo("closed 00:04:20:2b:05:91");
        assertThat(events.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void theServerSendsFramesWithTheirLength() throws Exception {
        try (Socket player = new Socket("localhost", server.port())) {
            frame(new DataOutputStream(player.getOutputStream()), "HELO", helo());
            assertThat(next()).startsWith("HELO");

            connection.send("audg", new byte[]{1, 2, 3});
            DataInputStream in = new DataInputStream(player.getInputStream());
            assertThat(in.readUnsignedShort()).isEqualTo(7);
            byte[] rest = new byte[7];
            in.readFully(rest);
            assertThat(new String(rest, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("audg");
            assertThat(rest[6]).isEqualTo((byte) 3);

            // closing from the server side: reported once, the player sees the end
            connection.close();
            assertThat(next()).isEqualTo("closed 00:04:20:2b:05:91");
            assertThat(in.read()).isEqualTo(-1);
            connection.send("audg", new byte[0]);   // dropped, no exception
        }
        assertThat(events.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void aFrameBeforeTheHeloClosesTheConnection() throws Exception {
        try (Socket player = new Socket("localhost", server.port())) {
            frame(new DataOutputStream(player.getOutputStream()), "STAT", new byte[53]);
            player.setSoTimeout(2000);
            assertThat(player.getInputStream().read()).isEqualTo(-1);
        }
        assertThat(events.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    private String next() throws InterruptedException {
        String event = events.poll(5, TimeUnit.SECONDS);
        assertThat(event).as("event").isNotNull();
        return event;
    }

    private static void frame(DataOutputStream out, String op, byte[] data) throws IOException {
        out.write(op.getBytes(StandardCharsets.US_ASCII));
        out.writeInt(data.length);
        out.write(data);
        out.flush();
    }

    private static byte[] helo() {
        return ByteBuffer.allocate(20).put((byte) 12).put((byte) 0).put(HexFormat.of().parseHex("0004202b0591"))
                .array();
    }
}
