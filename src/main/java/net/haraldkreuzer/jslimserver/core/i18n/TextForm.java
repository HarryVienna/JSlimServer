package net.haraldkreuzer.jslimserver.core.i18n;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;

/**
 * How long the texts may be for their reader. Some tokens have a short form (Perl: the strings ending in _ABBR); a
 * reader with little room gets it.
 */
public enum TextForm {

    /** the texts as they are */
    FULL,
    /** SqueezePlay in menu mode: the short form of the texts that have one for small screens (Perl: $tags->{menuMode}) */
    SMALL_SCREEN,
    /** a narrow display: the short form of every text that has one (Perl: Slim::Display::Boom::string) */
    SHORT;

    /**
     * The form of the texts for a player's device and the clients that ask for it (Perl: $client->string, and cstring
     * with the client): short on a narrow display, else full (also for a player before its first HELO, without a
     * device: null)
     */
    public static TextForm of(DeviceProfile profile) {
        return profile != null && profile.display().narrow() ? SHORT : FULL;
    }

    /** The form of the texts in a menu of SqueezePlay (menu:1): at least the short forms for small screens */
    public TextForm inMenuMode(boolean menuMode) {
        return menuMode && this == FULL ? SMALL_SCREEN : this;
    }
}
