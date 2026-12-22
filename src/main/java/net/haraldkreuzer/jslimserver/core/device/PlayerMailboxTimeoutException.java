package net.haraldkreuzer.jslimserver.core.device;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import java.time.Duration;

/** A {@link PlayerMailbox#call} did not finish in time — the player is busy or waits for another mailbox. */
public class PlayerMailboxTimeoutException extends RuntimeException {

    public PlayerMailboxTimeoutException(PlayerId playerId, Duration timeout) {
        super("Mailbox of " + playerId + " did not answer within " + timeout.toSeconds() + " s");
    }
}
