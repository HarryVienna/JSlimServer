package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.favorites.PlayerPresets;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * The player's ten presets on the buttons (Perl: Slim::Buttons::Common 'playPreset', 'preset', 'favorites' with
 * addN; Client::setPreset): a preset button or a short number key plays one, holding a number key 5 seconds (or a
 * preset button) saves what the shown screen has selected ({@link Screen#item()}), else the playing song.
 * <p>
 * Unlike Perl: Perl plays a preset with a parser, or a remote playlist, through XMLBrowser::playItem (the remote
 * feeds); there is no reading of remote feeds yet, so here it plays as its URL.
 */
@Component
public class Presets {

    private static final Logger LOGGER = LoggerFactory.getLogger(Presets.class);

    /** Perl: holding a number key this long saves the preset */
    private static final Duration HOLD_TO_SAVE = Duration.ofSeconds(5);

    private final PlayerSettingsService settings;
    private final PlayerControl control;
    private final UrlItems urlItems;
    private final NowPlaying nowPlaying;
    private final PlayerMailboxes mailboxes;
    private final Buttons buttons;
    private final Translations translations;
    private final ProtocolHandlers protocols;
    private final PlayerPresets playerPresets;

    public Presets(PlayerSettingsService settings, PlayerControl control, UrlItems urlItems,
                   NowPlaying nowPlaying, PlayerMailboxes mailboxes, Buttons buttons, Translations translations,
                   ProtocolHandlers protocols, PlayerPresets playerPresets) {
        this.protocols = protocols;
        this.playerPresets = playerPresets;
        this.translations = translations;
        this.settings = settings;
        this.control = control;
        this.urlItems = urlItems;
        this.nowPlaying = nowPlaying;
        this.mailboxes = mailboxes;
        this.buttons = buttons;
    }

    /**
     * Perl: 'playPreset' — an audio or playlist preset plays (the playing song briefly, the preset as a popup to
     * SqueezePlay); else the message that it is not defined. 0 is the tenth.
     */
    public void play(Player player, int digit) {
        int slot = digit == 0 ? 10 : digit;
        Optional<PlayerSettings.Preset> preset = settings.get(PlayerSettings.AREA, player.id()).preset(slot)
                .filter(p -> p.kind() != UrlKind.LINK);
        if (preset.isEmpty()) {
            LOGGER.info("{}: can't play preset number {} - not an audio entry", player.id(), slot);
            brief(player, DisplayParts.ofLines(translations.text(player.profile(), "PRESETS_NOT_DEFINED", slot)));
            return;
        }
        String url = preset.get().url();
        String title = preset.get().title();
        if (preset.get().parser().isPresent() || preset.get().kind() == UrlKind.PLAYLIST && protocols.isRemoteURL(url))
            LOGGER.info("{}: preset {} plays as its URL until the plugins (Perl: XMLBrowser::playItem)", player.id(), slot);
        LOGGER.info("{}: playing preset number {} {} {}", player.id(), slot, title, url);
        Display.of(player).ifPresent(display -> PlaybackMessages.showStatus(player, display, nowPlaying,
                nowPlaying.currentSongPopup(player, null), PlaybackMessages.STATE));
        control.execute(player.id(), new PlayerCommand.Load(urlItems.of(url, title, preset.get().image().orElse(null)),
                0, null, false, PlayerCommand.Origin.ITEM));
        brief(player, DisplayParts.ofPopup(new Popup.Play(List.of(translations.text(player.profile(), "PRESET", slot),
                title))));
    }

    /**
     * Perl: 'preset' — a number key held: "Preset N (hold to save)" for 5 seconds, then it saves; released before, it
     * plays (preset_releaseN)
     */
    public void hold(Player player, String arg) {
        boolean release = arg.startsWith("release");
        String digit = release ? arg.substring("release".length()) : arg;
        int num = digit.isEmpty() || digit.equals("0") ? 10 : Integer.parseInt(digit);
        if (release) {
            if (IrState.of(player).holdTime() < HOLD_TO_SAVE.toSeconds())
                buttons.press(player, "playPreset_" + num, IrState.of(player).getLastTime(), null, true);
            return;
        }
        Display display = Display.of(player).orElse(null);
        if (display == null) return;
        // Perl: the screen as it is, with "Preset N" in the one line of the large font or the hint in the top line
        Lines shown = display.curLines();
        Lines.Builder lines = shown != null ? shown.toBuilder() : Lines.builder();
        if (display.linesPerScreen() == 1) lines.line1(translations.text(player.profile(), "PRESET", num));
        else lines.line0(translations.text(player.profile(), "PRESET_HOLD_TO_SAVE", num));
        // Perl: the callback of the showBriefly — it runs when the message ends: after 5 seconds, or earlier when
        // another message replaces it (the playing preset after a short press); only a key still held saves
        // Perl: $display->{'jive'} = undef — nothing to SqueezePlay
        display.showBriefly(lines.transition(Transition.CUT).build(), Brief.of(HOLD_TO_SAVE).withPopup(Popup.NONE)
                .withDone(() -> {
            if (IrState.of(player).holdTime() > HOLD_TO_SAVE.toSeconds()) {
                // Perl: on a timer, so it happens after the showBriefly ends and its screen updates are seen
                mailboxes.of(player.id()).post(() ->
                        buttons.press(player, "favorites_add" + num, IrState.of(player).getLastTime(), null, true));
            }
        }));
    }

    /**
     * Perl: 'favorites' with addN — what the shown screen has selected becomes preset N (Client::setPreset), with a
     * message; slot 0 saves nothing but shows the message (Perl: setPreset returns unless slot).
     * If the screen has nothing playable selected (a screensaver, a settings menu, the entry Now Playing),
     * the playing song is saved. Perl logs "No valid url found" and saves nothing, so the button seemed
     * to work only sometimes; the message shows what was saved.
     */
    public void save(Player player, int slot) {
        Optional<Playable> item = ScreenStack.of(player).top().flatMap(Screen::item)
                .or(() -> nowPlaying.playingSong(player))
                .filter(p -> p.url() != null && p.title() != null);
        if (item.isEmpty()) {
            LOGGER.error("Error: No valid url found, not adding favorite!");
            return;
        }
        Playable saved = playerPresets.store(player.id(), slot, item.get());
        brief(player, DisplayParts.ofLines(translations.text(player.profile(), "PRESET_ADDING", slot),
                saved.title()));
    }

    /**
     * Perl: Jive jiveFavoritesCommand set_preset — what a controller chose becomes preset N (Client::setPreset), by
     * the same rule; the message is only a popup for the controller
     */
    public void save(Player player, int slot, Playable chosen) {
        Playable saved = playerPresets.store(player.id(), slot, chosen);
        brief(player, DisplayParts.ofPopup(new Popup.Play(List.of(
                translations.text(player.profile(), "PRESET_ADDING", slot), saved.title()))));
    }

    private static void brief(Player player, DisplayParts parts) {
        Display.of(player).ifPresent(display -> display.showBriefly(parts, 0));
    }
}
