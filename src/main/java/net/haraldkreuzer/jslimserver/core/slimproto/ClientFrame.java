package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

/**
 * A frame from a player (Perl: Slim::Networking::Slimproto %message_handlers), decoded by {@link FrameDecoder}.
 * Hex values of IR and button codes are upper case.
 */
public sealed interface ClientFrame {

    /** The four letters of the frame */
    String op();

    /**
     * HELO — a player says hello (Perl: _hello_handler).
     *
     * @param id           the player: the MAC of the HELO, where the server's player ids come from
     * @param uuid         lower case hex like Perl's H32, null for older firmware
     * @param capabilities what newer firmware appends after byte 36 ("Model=…,MaxSampleRate=…"), "" if none
     */
    record Helo(int deviceId, int revision, PlayerId id, String uuid, boolean bitmapped, boolean reconnect,
                int wlanChannels, long bytesReceived, String lang, String capabilities) implements ClientFrame {

        @Override
        public String op() {
            return "HELO";
        }
    }

    /**
     * STAT — the player's status (Perl: _stat_handler, struct status_struct). Older firmware sends fewer fields; the
     * missing ones are 0, {@link #length} tells how many came.
     *
     * @param fullnessA buffer size (Squeezebox 1 before revision 20: read pointer)
     * @param fullnessB buffer fullness (Squeezebox 1 before revision 20: write pointer)
     */
    record Stat(String event, int numCrlf, int masInitialized, int masMode, long fullnessA, long fullnessB,
                long bytesReceived, int signalStrength, long jiffies, long outputBufferSize, long outputBufferFullness,
                long elapsedSeconds, int voltage, long elapsedMilliseconds, long serverTimestamp, int errorCode,
                int length) implements ClientFrame {

        /** The length up to elapsed_milliseconds — shorter frames carry no play position */
        public static final int WITH_ELAPSED_MILLISECONDS = 47;

        @Override
        public String op() {
            return "STAT";
        }

        public boolean hasPlayPosition() {
            return length >= WITH_ELAPSED_MILLISECONDS;
        }
    }

    /** IR — a code from the remote control (Perl: _ir_handler) */
    record Ir(long time, String code) implements ClientFrame {
        @Override
        public String op() {
            return "IR  ";
        }
    }

    /** BUTN — a button on the device (Transporter, Boom; Perl: _button_handler) */
    record Button(long time, String code) implements ClientFrame {
        @Override
        public String op() {
            return "BUTN";
        }
    }

    /** KNOB — the knob of the Transporter or Boom turned (Perl: _knob_handler) */
    record Knob(long time, int position, int sync) implements ClientFrame {
        @Override
        public String op() {
            return "KNOB";
        }
    }

    /** DSCO — the player's data connection closed (Perl: _disco_handler) */
    record Disconnect(int reason) implements ClientFrame {

        private static final String[] REASONS = {"Connection closed normally", "Connection reset by local host",
                "Connection reset by remote host", "Connection is no longer able to work", "Connection timed out"};

        @Override
        public String op() {
            return "DSCO";
        }

        public String reasonText() {
            return reason < REASONS.length ? REASONS[reason] : "Unknown reason " + reason;
        }
    }

    /** RESP — the HTTP response headers of a stream the player connected to (Perl: _http_response_handler) */
    record HttpResponse(byte[] headers) implements ClientFrame {
        @Override
        public String op() {
            return "RESP";
        }
    }

    /** ANIC — the player finished a display animation (Perl: _animation_complete_handler) */
    record AnimationComplete(byte[] data) implements ClientFrame {
        @Override
        public String op() {
            return "ANIC";
        }
    }

    /**
     * SETD — the player answers for one of the settings it keeps itself: the id, then the value as the player packs
     * it; only the id if it has no value (Perl: _settings_handler, Squeezebox2::playerSettingsFrame)
     */
    /**
     * Perl: Boom::lineInOutStatus — LIOS, unpack 'n': bit 0 a cable in the line in, bit 1 in the line out
     */
    record LineInOut(int state) implements ClientFrame {
        @Override
        public String op() {
            return "LIOS";
        }
    }

    record Setd(int id, byte[] value) implements ClientFrame {
        @Override
        public String op() {
            return "SETD";
        }
    }

    /** UREQ — the player asks for its firmware update (Perl: _update_request_handler, SDK5 and later) */
    record UpdateRequest() implements ClientFrame {
        @Override
        public String op() {
            return "UREQ";
        }
    }

    /** A frame the server does not handle yet (BODY, META, BYE!, DBUG, ALSS, RAWI …) */
    record Unhandled(String op, byte[] data) implements ClientFrame {
    }

    /** A known frame with a wrong length (Perl ignores these with a warning) */
    record Malformed(String op, int length) implements ClientFrame {
    }
}
