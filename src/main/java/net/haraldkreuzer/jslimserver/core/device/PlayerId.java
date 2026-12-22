package net.haraldkreuzer.jslimserver.core.device;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A player's id: its MAC address in one form, lower case with colons like the LMS ({@code 00:04:20:2b:05:91}); the
 * {@link #value} is also how it goes out (CLI, JSON-RPC, Cometd, the strm request).
 * <p>
 * The core knows a player only by this type. A text becomes an id at the boundary where it comes in: the HELO
 * (FrameDecoder), the requests of control (PlayerLookup, a menustatus subscription), the web (/stream, the current
 * cover), a settings file. There an invalid one is noticed, never by the receiver.
 */
public record PlayerId(String value) {

    private static final Pattern MAC = Pattern.compile("[0-9a-f]{2}(:[0-9a-f]{2}){5}");

    public PlayerId {
        value = value.toLowerCase(Locale.ROOT);
        if (!MAC.matcher(value).matches()) throw new IllegalArgumentException("not a player id: " + value);
    }

    /** Whether the text is a MAC address in one of the spellings {@link #of} takes */
    public static boolean isValid(String mac) {
        return mac != null && MAC.matcher(mac.replace('-', ':').toLowerCase(Locale.ROOT)).matches();
    }

    /** The id in any usual spelling of a MAC address: upper or lower case, with {@code :} or {@code -}. */
    public static PlayerId of(String mac) {
        return new PlayerId(mac.replace('-', ':'));
    }

    /** The id as a file name: {@code 00-04-20-2b-05-91} (a colon is not allowed in Windows file names). */
    public String fileName() {
        return value.replace(':', '-');
    }

    @Override
    public String toString() {
        return value;
    }
}
