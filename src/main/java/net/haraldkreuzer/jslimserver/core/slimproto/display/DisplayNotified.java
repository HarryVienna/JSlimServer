package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

/**
 * Perl: Display::notify('showbriefly', …) — a brief message of the display, for the subscribers of displaystatus
 * (Jive players show its popup); the display reports no other kind (update/bits are not implemented). Published in
 * the player's mailbox.
 */
public record DisplayNotified(PlayerId playerId, DisplayParts parts, int durationMs) {
}
