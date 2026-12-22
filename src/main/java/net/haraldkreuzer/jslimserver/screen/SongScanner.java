package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.screen.widget.Slider;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.RemoteFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;

/**
 * Moving within the playing song on a player with a display (Perl: Slim::Plugin::SongScanner::Plugin): holding FWD or
 * REW opens a slider over the song; fwd/rew jump by 10 s, the slider moves by a step, holding fwd/rew moves it on; a
 * moment after the last move, with play, right or left the song goes there. Without a key for 15 s it closes.
 * <p>
 * Like Perl, two screens: the scanner's own mode (its functions and button map) and the slider (INPUT.Bar) above it,
 * which passes play, pause, fwd and rew back to it.
 * <p>
 * TODO Perl: the entry "Song Scanner" in Extras (the home option PLUGINS, see HomeMenu) — opened from there
 * (jumpToMode 0) the scanner stays after play, right and left.
 */
@Component
public class SongScanner {

    private static final Logger LOGGER = LoggerFactory.getLogger(SongScanner.class);

    /** Perl: $modeName — the name the button maps know the scanner by */
    public static final String NAME = "Slim::Plugin::SongScanner::Plugin";
    private static final String BAR = "INPUT.Bar";

    /** Perl: $JUMP_INTERVAL */
    private static final double JUMP_INTERVAL = 10;
    /** Perl: $LOCAL_UPDATE_INTERVAL, $REMOTE_UPDATE_INTERVAL — how long after a move the song goes there */
    private static final double LOCAL_UPDATE_INTERVAL = 0.4;
    private static final double REMOTE_UPDATE_INTERVAL = 2.0;
    /** Perl: $EXITMODE_INTERVAL */
    private static final double EXITMODE_INTERVAL = 15;
    /** Perl: setTimer +1 at the start, then +0.1 */
    private static final Duration FIRST_TICK = Duration.ofSeconds(1);
    private static final Duration TICK = Duration.ofMillis(100);

    private final Widgets widgets;
    private final Translations translations;
    private final PlayerMailboxes mailboxes;

    public SongScanner(Widgets widgets, Translations translations, PlayerMailboxes mailboxes,
                       RemoteFiles remoteFiles) {
        this.mailboxes = mailboxes;
        this.widgets = widgets;
        this.translations = translations;
        // Perl: initPlugin — holding fwd and rew moves the scanner bar left/right
        remoteFiles.addModeDefaultMapping(NAME, Map.of("fwd.repeat", "song_scanner_fwd", "rew.repeat",
                "song_scanner_rew", "fwd.hold", "dead", "rew.hold", "dead"), true);
    }

    /** Perl: _jumptoscanner — the function song_scanner (fwd.hold, rew.hold): pushModeLeft the scanner */
    public void open(Player player) {
        if (Display.of(player).isEmpty()) return;
        ScreenStack.of(player).push(new Scanner(player));
    }

    private static double now() {
        return System.nanoTime() / 1e9;
    }

    /** Perl: _formatTime */
    static String formatTime(double seconds) {
        long s = (long) seconds;
        long hrs = s / 3600;
        long mins = (s % 3600) / 60;
        long secs = s % 60;
        return hrs > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", hrs, mins, secs)
                : String.format(Locale.ROOT, "%02d:%02d", mins, secs);
    }

    /** The scanner's mode for one opening (Perl: the plugin's mode with its pluginData) */
    private final class Scanner implements Screen {

        private final Player player;
        /** Perl: playingSong — the song it was opened for */
        private Song song;
        /** Perl: offset — the position selected in the bar */
        private double offset;
        /** Perl: lastUpdateTime — when the bar was moved last, 0 if the song is there */
        private double lastUpdateTime;
        /** Perl: exitModeTime */
        private double exitModeTime;
        /** Perl: activeFfwRew — the ticks since the start */
        private int activeFfwRew;
        /** Perl: updateInterval */
        private double updateInterval;
        private double duration;
        private Slider bar;
        private ScheduledFuture<?> timer;

        Scanner(Player player) {
            this.player = player;
        }

        @Override
        public String name() {
            return NAME;
        }

        /** Perl: setScanMode — 'push' opens the bar (or tells why not), 'pop' (back from the bar) leaves too */
        @Override
        public void entered(Move how) {
            if (how == Move.POP) {
                stopTimer();
                ScreenStack.of(player).popRight();
                return;
            }
            Playback playback = player.playback().orElse(null);
            song = playback != null ? playback.playingSong() : null;
            String error = null;
            if (song == null) {
                error = translations.text(player.profile(), "SONGSCANNER_ERR_NOTRACK");
            } else {
                updateInterval = song.isRemote() ? REMOTE_UPDATE_INTERVAL : LOCAL_UPDATE_INTERVAL;
                duration = song.getDuration();
                if (duration <= 0) {
                    error = translations.text(player.profile(), "SONGSCANNER_ERR_UNKNOWNSIZE");
                } else if (!song.canSeek()) {
                    // Perl: Protocols::File canSeekError — the type of the song
                    // TODO Perl: Protocols::HTTP canSeekError (the remote errors: bitrate, type)
                    error = translations.text(player.profile(), "SEEK_ERROR_TYPE_NOT_SUPPORTED", contentType(song));
                }
            }
            if (error != null) {
                // Perl: handledTransition, a brief error and back
                String message = error;
                Display.of(player).ifPresent(display -> {
                    // the mode has no lines of its own: under the message the display is empty
                    display.setCurLines(Lines.builder().line0("").line1("").build());
                    display.showBriefly(Lines.builder().line0(message).line1("").build(),
                            Brief.of(Duration.ofMillis(1500)).withScrollToEnd(true).withPopup(Popup.NONE)
                                    .withDone(() -> ScreenStack.of(player).goBack()));
                });
                return;
            }
            offset = songTime();
            exitModeTime = now() + EXITMODE_INTERVAL;
            bar = widgets.slider(player, BAR)
                    .range(() -> 0, () -> duration, () -> 0, Math.max(1, Math.min(5, duration / 100)))
                    .value(offset)
                    .tracking(() -> offset)
                    .header(value -> translations.text(player.profile(), "SONGSCANNER_SET") + headerValue())
                    .overlays(value -> formatTime(value) + " / -" + formatTime(duration - value), value -> null)
                    .onChange(change -> {
                        offset = change.value();
                        lastUpdateTime = now();
                        exitModeTime = now() + EXITMODE_INTERVAL;
                    })
                    .onExit((value, exitType) -> exit(exitType))
                    .onLeave(this::exit);
            ScreenStack.of(player).push(bar);
            timer = mailboxes.of(player.id()).schedule(this::tick, FIRST_TICK);
        }

        /** Perl: the mode has no lines of its own (handledTransition) */
        @Override
        public void draw() {
            Display.of(player).ifPresent(display -> display.update(Lines.builder().line0("").line1("").build()));
        }

        /**
         * Perl: headerValue — while nothing is selected the bar follows the song and has no cursor; while a position is
         * selected the cursor shows the song; paused: " (Paused)"
         */
        private String headerValue() {
            String rate = player.playback().map(Playback::isPaused).orElse(false)
                    ? " (" + translations.text(player.profile(), "PAUSED") + ")" : "";
            return " " + rate + " ";
        }

        /** Perl: the header's refresh at each update — the bar follows the song while nothing is selected */
        private void follow() {
            if (lastUpdateTime == 0) {
                offset = songTime();
                bar.value(offset).cursor(null);
            } else {
                bar.cursor(songTime());
            }
        }

        /** Perl: _timerHandler */
        private void tick() {
            timer = null;
            // Do nothing if we're no longer in the scanner (top of stack should be Input.Bar)
            List<Screen> stack = ScreenStack.of(player).all();
            if (stack.size() < 2 || stack.get(0) != bar || stack.get(1) != this) return;
            // Exit if the playing song has changed since the scanner was started
            if (player.playback().map(Playback::playingSong).orElse(null) != song) {
                ScreenStack.of(player).popRight();
                return;
            }
            // If there's a change to be applied and sufficient time has elapsed since the last change, apply it
            if (lastUpdateTime > 0 && now() - lastUpdateTime >= updateInterval) {
                // Perl: suppressStatus('all') around gototime — the jump of the playback here shows no status
                gotoTime(offset);
                lastUpdateTime = 0;
            }
            // Pop the mode if nothing has happened for EXITMODE_TIME
            if (now() > exitModeTime) {
                ScreenStack.of(player).popRight();
                return;
            }
            follow();
            bar.draw();
            activeFfwRew++;
            timer = mailboxes.of(player.id()).schedule(this::tick, TICK);
        }

        /** Perl: _scannerExitHandler — apply a pending position; play resumes a paused song; back */
        private void exit(String exitType) {
            String type = exitType.toUpperCase(Locale.ROOT);
            if (!List.of("PLAY", "RIGHT", "LEFT", "PUSH").contains(type)) return;
            boolean paused = player.playback().map(Playback::isPaused).orElse(false);
            if (lastUpdateTime > 0) gotoTime(offset);
            if (type.equals("PLAY") && paused) player.playback().ifPresent(Playback::resume);
            lastUpdateTime = 0;
            // Perl: jumpToMode — opened by its button, it leaves with the bar (popMode: the scanner below is entered
            // again and leaves too); also when another screen comes over the bar (PUSH: Perl leaves the bar before
            // pushing, the new screen then comes over the one below the scanner)
            stopTimer();
            ScreenStack.of(player).goBack();
        }

        /** Perl: %functions — what the bar passes back */
        @Override
        public boolean button(String function) {
            switch (function) {
                case "right" -> exit("RIGHT");
                case "left" -> exit("LEFT");
                case "play" -> exit("PLAY");
                case "pause" -> pause();
                case "jump_fwd" -> jump(JUMP_INTERVAL);
                case "jump_rew" -> jump(-JUMP_INTERVAL);
                case "song_scanner_fwd" -> {
                    if (activeFfwRew > 1 && bar != null) bar.button("up");
                }
                case "song_scanner_rew" -> {
                    if (activeFfwRew > 1 && bar != null) bar.button("down");
                }
                default -> {
                    return false;
                }
            }
            return true;
        }

        /** Perl: the function pause — apply a pending position, then pause or resume */
        private void pause() {
            if (lastUpdateTime > 0) {
                gotoTime(offset);
                lastUpdateTime = 0;
            }
            player.playback().ifPresent(playback -> {
                if (playback.isPaused()) playback.resume();
                else playback.pause();
            });
            exitModeTime = now() + EXITMODE_INTERVAL;
            if (bar != null) bar.draw();
        }

        /** Perl: _jump — by the interval, not beyond two intervals before the end, not before the start */
        private void jump(double interval) {
            if (interval > 0 && offset + 2 * interval < duration) {
                offset += interval;
            } else if (interval < 0) {
                offset = offset > -interval ? offset + interval : 0;
            } else {
                return;
            }
            lastUpdateTime = now();
            exitModeTime = now() + EXITMODE_INTERVAL;
            if (bar != null) {
                bar.value(offset);
                bar.draw();
            }
        }

        /** Perl: Source::gototime */
        private void gotoTime(double seconds) {
            LOGGER.debug("{}: scanner goes to {}", player.id(), seconds);
            player.playback().ifPresent(playback -> playback.jumpToTime(seconds));
        }

        private double songTime() {
            return player.playback().map(Playback::playingSongElapsed).orElse(0.0);
        }

        private void stopTimer() {
            if (timer != null) timer.cancel(false);
            timer = null;
        }

        private String contentType(Song song) {
            return song.getTrack() != null && song.getTrack().getContent_type() != null
                    ? song.getTrack().getContent_type() : "";
        }
    }
}
