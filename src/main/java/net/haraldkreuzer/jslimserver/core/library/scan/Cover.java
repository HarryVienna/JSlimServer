package net.haraldkreuzer.jslimserver.core.library.scan;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The picture of a track: the one in its file, else the image file of its folder
 *
 * @param value what the track keeps of it (Perl: tracks.cover): the size of the embedded picture, or the path of the
 *              image file
 * @param mtime when the file that holds the picture was changed: the audio file or the image file (seconds)
 * @param size  the size of that file
 */
record Cover(String value, long mtime, long size) {

    /** Perl: a cover of digits is the size of an embedded picture */
    static boolean isEmbedded(String value) {
        return value != null && value.matches("\\d+");
    }

    /**
     * Perl: Slim::Schema::Track generateCoverId — the id clients load the picture by: the first 8 hex digits of
     * md5(url . mtime . size), so another picture has another id; null for an empty file
     */
    String id(String trackUrl) {
        if (mtime == 0 || size == 0) return null;
        try {
            byte[] hash = MessageDigest.getInstance("MD5")
                    .digest((trackUrl + mtime + size).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
