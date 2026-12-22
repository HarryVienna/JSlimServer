package net.haraldkreuzer.jslimserver.core.menu;

import net.haraldkreuzer.jslimserver.core.player.Player;

/**
 * For whom a menu is built: the player (null without one) and whether the client offers playing and changing the
 * play queue as entries of the menu (Perl: the menuMode of SqueezePlay; the web too). A player with play and add
 * buttons and the plain CLI do not: they get the information only.
 */
public record MenuContext(Player player, boolean actionEntries) {
}
