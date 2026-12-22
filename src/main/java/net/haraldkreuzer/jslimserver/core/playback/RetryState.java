package net.haraldkreuzer.jslimserver.core.playback;

/**
 * Retries of a remote song that stopped too early (Perl: $song->retryData, bug 3161).
 *
 * @param count  retries so far
 * @param startMillis when retrying began
 */
public record RetryState(int count, long startMillis) {

    RetryState next() {
        return new RetryState(count + 1, startMillis);
    }
}
