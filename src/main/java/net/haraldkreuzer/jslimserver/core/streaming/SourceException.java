package net.haraldkreuzer.jslimserver.core.streaming;

/** A remote source could not be resolved or opened; the token is the string the player shows (Perl: error token). */
public class SourceException extends Exception {

    private final String token;

    public SourceException(String token, String message) {
        super(message);
        this.token = token;
    }

    public String token() {
        return token;
    }
}
