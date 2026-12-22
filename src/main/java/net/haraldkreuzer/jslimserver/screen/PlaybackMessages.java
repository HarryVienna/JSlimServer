package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlaybackMessage;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * The messages of the playback on the player's display and as popups on SqueezePlay (Radio, Touch): the buffering of
 * a stream (Perl: Player::_buffering), the messages of the engine (StreamingController::_playersMessage). On a
 * Transporter they go to screen 2 while it shows Now Playing (Perl: msgOnScreen2). In the player's mailbox, where the
 * device and the engine publish.
 * The short Now Playing after a pause, a resume, a stop and a jump (Perl: playcontrolCommand, playlistJumpCommand).
 */
@Component
public class PlaybackMessages {

    /** Perl: showBriefly duration 1 of each buffering status */
    private static final Duration STATUS = Duration.ofSeconds(1);
    /** Perl: duration 2 of "Rebuffering failed" */
    private static final Duration FAILED = Duration.ofSeconds(2);
    /** Perl: jive duration 500 of the buffering popup */
    private static final Duration POPUP = Duration.ofMillis(500);
    /** Perl: showBriefly's default duration — the status after a pause, a resume or a stop */
    static final Duration STATE = Duration.ofSeconds(1);
    /** Perl: playlistJumpCommand showBriefly($parts, { duration => 2 }) — the status after a jump */
    private static final Duration JUMP = Duration.ofSeconds(2);
    /** Perl: syncPeriodicUpdates($client, Time::HiRes::time() + 0.1) */
    private static final Duration SYNC = Duration.ofMillis(100);

    private final Players players;
    private final NowPlaying nowPlaying;
    private final Translations translations;

    public PlaybackMessages(Players players, NowPlaying nowPlaying, Translations translations) {
        this.translations = translations;
        this.players = players;
        this.nowPlaying = nowPlaying;
    }

    /** Perl: _buffering — the status while a stream buffers, then the screen again */
    @EventListener
    public void on(PlayerEvent.Buffering event) {
        Player player = players.of(event.playerId()).orElse(null);
        Display display = player != null ? Display.of(player).orElse(null) : null;
        if (display == null) return;

        switch (event.stage()) {
            case DONE -> {
                // Perl: $client->display->updateMode(0); $client->update()
                display.setUpdateMode(0);
                ScreenStack.of(player).refresh();
            }
            case FAILED -> {
                if (!shows(player, event.started())) return;
                String failed = translations.text(player.profile(), "REBUFFERING_FAILED");
                Lines lines = display.linesPerScreen() == 1
                        ? Lines.builder().line1(failed).build()
                        : Lines.builder().line0(translations.text(player.profile(), "NOW_PLAYING") + ": " + failed)
                                .line1(event.title()).build();
                // Without 'icon-id', SqueezePlay shows no image here
                show(player, display, lines, Brief.of(FAILED).withPopup(new Popup.Play(List.of(failed))));
            }
            default -> {
                // Only show buffering status if no user activity on player or we're on the Now Playing screen
                if (!shows(player, event.started())) return;
                String status = switch (event.stage()) {
                    case CONNECTING -> translations.text(player.profile(), "CONNECTING_FOR");
                    case REBUFFERING -> translations.text(player.profile(), "REBUFFERING") + " " + event.percent()
                            + "%";
                    default -> translations.text(player.profile(), "BUFFERING") + " " + event.percent() + "%";
                };
                Lines lines = display.linesPerScreen() == 1
                        ? Lines.builder().line1(status).build()
                        : Lines.builder().line0(translations.text(player.profile(), "NOW_PLAYING") + " (" + status
                                + ")")
                                .line1(event.title()).build();
                display.setUpdateMode(0);
                // Bug 17937: leave the title alone (empty string is noticed in SP) for these sorts of message
                show(player, display, lines, Brief.of(STATUS).withBlockUpdate(true)
                        .withPopup(new Popup.Song(List.of(status, ""), POPUP)));
            }
        }
    }

    /**
     * Perl: StreamingController::_playersMessage — the message and the song's title (the whole Now Playing for
     * NOW_PLAYING), running to the end of a line too long; an error holds back the other updates.
     * Without the icon of the song in the popup, SqueezePlay shows none with it. TODO Perl:
     * suppressPlayersMessage of a protocol handler (none needs it yet); firstline
     */
    @EventListener
    public void on(PlayerEvent.Message event) {
        Player player = players.of(event.playerId()).orElse(null);
        Display display = player != null ? Display.of(player).orElse(null) : null;
        if (display == null) return;

        boolean error = event.message() == PlaybackMessage.ERROR;
        // Perl: (uc($message) eq $message) ? $master->string($message) : $message
        String token = error ? event.error() : event.message().name();
        String line1 = token != null && token.equals(token.toUpperCase(Locale.ROOT))
                ? translations.text(player.profile(), token) : token;
        String line2 = player.playback()
                .filter(playback -> event.index() >= 0 && event.index() < playback.count())
                .map(playback -> playback.title(event.index())).orElse("");

        // use full now playing display if NOW_PLAYING message to get overlay
        Lines lines = event.message() == PlaybackMessage.NOW_PLAYING
                ? nowPlaying.currentSongLines(player).toBuilder().screen2(null).build()
                : Lines.builder().line0(line1).line1(line2).build();
        List<String> text = List.of(line1, line2);
        Popup popup = error ? new Popup.Play(text, event.duration()) : new Popup.Song(text, event.duration());
        Brief brief = Brief.of(event.duration()).withScrollToEnd(true).withBlockUpdate(error).withPopup(popup);
        show(player, display, lines, brief);
    }

    /**
     * Perl: playcontrolCommand and playlistJumpCommand — showBriefly(currentSongLines({ suppressDisplay =>
     * suppressStatus, jiveIconStyle })): the lines of Now Playing with the popup; while screen 2 of the Transporter
     * shows Now Playing the popup only (jive => undef without it), which ends a message before and lets screen 2
     * update; after a jump the periodic updates come at once (syncPeriodicUpdates)
     */
    @EventListener
    public void on(PlayerEvent.StatusShown event) {
        Player player = players.of(event.playerId()).orElse(null);
        Display display = player != null ? Display.of(player).orElse(null) : null;
        if (display == null) return;

        Popup.Jump jump = event.style() == null ? null : switch (event.style()) {
            case FWD -> Popup.Jump.FWD;
            case REW -> Popup.Jump.REW;
        };
        Popup popup = event.popup() ? nowPlaying.currentSongPopup(player, jump) : Popup.NONE;
        showStatus(player, display, nowPlaying, popup, event.jump() ? JUMP : STATE);
        if (event.jump()) ScreenStack.of(player).syncUpdates(SYNC);
    }

    /**
     * Perl: showBriefly(currentSongLines({ suppressDisplay => suppressStatus })) — the status of playcontrolCommand,
     * playlistJumpCommand and playPreset: the lines of Now Playing with the popup; while screen 2 of the Transporter
     * shows Now Playing the popup only
     */
    static void showStatus(Player player, Display display, NowPlaying nowPlaying, Popup popup, Duration duration) {
        if (ScreenStack.of(player).screen2ShowsNowPlaying()) {
            display.showBriefly(DisplayParts.ofPopup(popup), (int) duration.toMillis());
        } else {
            display.showBriefly(nowPlaying.currentSongLines(player), Brief.of(duration).withPopup(popup));
        }
    }

    /** Perl: sleepCommand — the popup of the sleep time (an icon for the times with a style on SqueezePlay) */
    @EventListener
    public void on(PlayerEvent.SleepChanged event) {
        players.of(event.playerId()).ifPresent(player -> Display.of(player).ifPresent(display -> display.showBriefly(
                DisplayParts.ofPopup(new Popup.Sleep(event.remaining(), SleepText.of(player, translations))), 0)));
    }

    /**
     * Perl: showingNowPlaying || lastIRTime < bufferStarted — the player shows Now Playing, or no button came since
     * the buffering began
     */
    private boolean shows(Player player, double started) {
        return nowPlaying.showingNowPlaying(player) || IrState.of(player).getLastActivity() < started;
    }

    /**
     * Perl: showBriefly({ $screen => { line => … }, jive => { … } }) — the lines on the display (on screen 2 while it
     * shows Now Playing), the popup of the brief on SqueezePlay
     */
    private static void show(Player player, Display display, Lines lines, Brief brief) {
        display.showBriefly(lines, brief.withScreen2(ScreenStack.of(player).screen2ShowsNowPlaying()));
    }
}
