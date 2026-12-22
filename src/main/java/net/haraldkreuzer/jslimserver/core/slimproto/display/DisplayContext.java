package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.slimproto.display.font.Fonts;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * What a display needs of its player: the player (its frames, profile and playback), its settings, its mailbox (the
 * timers of animations and scrolling run there), where its events go (the displaystatus notifications) — and the
 * display fonts of the server, which all displays share — and the texts in the server's language
 */
public record DisplayContext(Player player, Supplier<PlayerSettings> settings, PlayerMailbox mailbox,
                             Consumer<DisplayNotified> events, Fonts fonts,
                             Translations translations) {
}
