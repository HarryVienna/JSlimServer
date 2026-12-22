package net.haraldkreuzer.jslimserver.control.dispatch;

/** The status of a request with its code and its text (Perl: Slim::Control::Request %statusMap, getStatusText) */
public enum RequestStatus {
    NEW(0, "New"),
    DISPATCHABLE(1, "Dispatchable"),
    DISPATCHED(2, "Dispatched"),
    PROCESSING(3, "Processing"),
    DONE(10, "Done"),
    /** Perl has no text for it (commented out in %statusMap) */
    CALLBACK_DONE(11, ""),
    BAD_DISPATCH(101, "Bad dispatch!"),
    BAD_PARAMS(102, "Bad params!"),
    MISSING_CLIENT(103, "Missing client!"),
    UNKNOWN_IN_DISPATCH_TABLE(104, "Unknown in dispatch table"),
    BAD_LOGITECH_MEDIA_SERVER_CONFIG(105, "Bad Logitech Media Server config");

    private final int code;
    private final String text;

    RequestStatus(int code, String text) {
        this.code = code;
        this.text = text;
    }

    public int getCode() {
        return code;
    }

    /** Perl: getStatusText — what the error messages of Cometd show */
    public String getText() {
        return text;
    }

    public static RequestStatus fromCode(int code) {
        for (RequestStatus status : RequestStatus.values()) {
            if (status.getCode() == code) {
                return status;
            }
        }
        throw new IllegalArgumentException("Invalid RequestStatus code: " + code);
    }
}
