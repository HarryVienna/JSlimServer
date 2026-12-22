package net.haraldkreuzer.jslimserver.core.slimproto.display;

import lombok.With;

import java.time.Duration;

/**
 * How a brief message shows (Perl: the args of Display::showBriefly).
 *
 * @param duration    how long it shows; zero: one second (Perl: $duration || 1)
 * @param blockUpdate no other update while it shows (Perl: block — updateMode 2), else only the periodic ones are
 *                    held back
 * @param scrollToEnd a line too long runs once to its end, then the message ends a pause later instead of after the
 *                    duration (Perl: scroll — update with scrollMode 3)
 * @param brightness  the level to show it at, the old one comes back after it; null: as it is
 * @param name        who owns the message (Perl: name — sbName); null for none
 * @param done        runs when the message has ended (Perl: callback); null for none
 * @param screen2     on screen 2 of the Transporter only, screen 1 stays (Perl: { screen2 => $parts })
 * @param popup       what the controllers show with the message, in the same showBriefly (Perl: $parts->{jive})
 */
@With
public record Brief(Duration duration, boolean blockUpdate, boolean scrollToEnd, Integer brightness, String name,
                    Runnable done, boolean screen2, Popup popup) {

    /** A message of this duration, nothing else; the controllers get its lines (Perl: no jive key) */
    public static Brief of(Duration duration) {
        return new Brief(duration, false, false, null, null, null, false, Popup.FROM_LINES);
    }

    /** Perl: $duration || 1 — the duration in ms, one second without one */
    long durationMs() {
        return duration.isZero() || duration.isNegative() ? 1000 : duration.toMillis();
    }
}
