package net.haraldkreuzer.jslimserver.control.menu;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicLong;

/** The session id of a browse session, the first node of item_id (8 hex digits) */
final class SessionIds {

    /** Numbers the ids, so that two made in the same instant differ */
    private static final AtomicLong COUNT = new AtomicLong();

    private SessionIds() {
    }

    /**
     * Perl: Slim::Utils::Misc::createUUID — substr(sha1_hex(Time::HiRes::time() . $$ . hostName()), 0, 8). A counter
     * in the seed instead of the host name: the clock alone repeats within a millisecond, the host name only ever
     * told servers apart
     */
    static String create() {
        String seed = (System.currentTimeMillis() / 1000.0) + "" + ProcessHandle.current().pid() + "/"
                + COUNT.incrementAndGet();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(seed.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
