package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.player.Player;

import java.util.List;

/**
 * The screensavers a player may choose for a saver setting (Perl: Slim::Buttons::Common validSavers). They are the
 * display's (core.screen ScreenSaverCatalog); the settings menu knows them only through this.
 */
public interface SaverChoices {

    /** A screensaver to choose: the value of the setting and the string token of its name */
    record Saver(String id, String nameToken) {}

    /** The savers the player may choose for SAVER_PLAYING, SAVER_STOPPED, SAVER_OFF or SAVER_ALARM */
    List<Saver> choices(Player player, PlayerSetting setting);
}
