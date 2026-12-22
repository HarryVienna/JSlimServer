package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen2Source;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.screen.runtime.Scroll;
import net.haraldkreuzer.jslimserver.screen.widget.NumberScroll;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.StreamDevice;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayMode;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.NoDisplay;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Now Playing on a player's display: the playing song with its progress, and browsing the play queue (Perl:
 * Slim::Buttons::Playlist, the 'playlist' mode; the lines of Slim::Player::Player currentSongLines and
 * nowPlayingModeLines). The browse position and whether the screen follows the playing song are fields of the screen;
 * it stays on the stack while other screens lie on it, so Perl's %playlistParams is not needed.
 * <p>
 * On the second screen of the Transporter, with extended text, the album and artist of the song; it also gives the
 * screen stack Now Playing for screen 2 under the other screens (Perl: lines2periodic).
 * <p>
 * TODO Perl: knob (knobListPos, the knob position of a Transporter), customPlaylistLines,
 * the metadata of remote tracks in the list and on screen 2 (getMetadataFor), the buffer of remote streams in
 * seconds instead of the fullness, isRetrying
 */
@Component
public class NowPlaying implements ScreenSaver {

    /** The name the button maps know the screen by */
    public static final String NAME = "playlist";
    /** Perl: the mode of the 'Now Playing (jump back)' screensaver, which shows the playing song */
    private static final String SCREENSAVER = ScreenSavers.JUMP_BACK;

    /** Opens track info for a song in the player's queue without coupling {@code NowPlaying} to {@code MenuScreens}. */
    @FunctionalInterface
    public interface TrackInfoOpener {
        Optional<Screen> queuedTrackInfo(Player player, int index);
    }

    private final Players players;
    private final PlayerControl control;
    private final PlayerSettingsService settings;
    private final Buttons buttons;
    private final SettingsStore store;
    private final ObjectProvider<TrackInfoOpener> trackInfoProvider;
    private final TrackInfoOpener directTrackInfo;
    private final Translations translations;
    private final DateFormats dateFormats;

    @Autowired
    public NowPlaying(Players players, PlayerControl control, PlayerSettingsService settings,
                      Buttons buttons, SettingsStore store, ObjectProvider<TrackInfoOpener> trackInfoProvider,
                      Translations translations, DateFormats dateFormats) {
        this.translations = translations;
        this.dateFormats = dateFormats;
        this.players = players;
        this.control = control;
        this.settings = settings;
        this.buttons = buttons;
        this.store = store;
        this.trackInfoProvider = trackInfoProvider;
        this.directTrackInfo = null;
    }

    /** Convenience constructor for unit tests without a Spring container. */
    public NowPlaying(Players players, PlayerControl control, PlayerSettingsService settings,
                      Buttons buttons, SettingsStore store, TrackInfoOpener trackInfoOpener,
                      Translations translations, DateFormats dateFormats) {
        this.translations = translations;
        this.dateFormats = dateFormats;
        this.players = players;
        this.control = control;
        this.settings = settings;
        this.buttons = buttons;
        this.store = store;
        this.trackInfoProvider = null;
        this.directTrackInfo = trackInfoOpener;
    }

    // =================================================================================================================
    // The screensaver 'Now Playing (jump back)' (Perl: Slim::Buttons::ScreenSaver, the mode 'screensaver')
    // =================================================================================================================

    @Override
    public String id() {
        return SCREENSAVER;
    }

    @Override
    public String nameToken() {
        return "SCREENSAVER_JUMP_BACK_NAME";
    }

    /** Perl: addSaver('screensaver', …, 'PLAY') */
    @Override
    public Set<Kind> kinds() {
        return Set.of(Kind.PLAY);
    }

    @Override
    public Screen screen(Player player, String name) {
        return new JumpBack(player);
    }

    // =================================================================================================================
    // For other screens
    // =================================================================================================================

    /** A new Now Playing screen for the player, to push (Perl: pushMode($client, 'playlist')) */
    public Screen screen(Player player) {
        return new Browser(player);
    }

    /** The playing song as a preset (Presets#save, when the screen has nothing selected); empty with an empty queue */
    public Optional<Playable> playingSong(Player player) {
        return player.playback().flatMap(playback -> playback.playable(playback.playingSongIndex()));
    }

    /** Perl: showingNowPlaying — the display shows the playing song */
    public boolean showingNowPlaying(Player player) {
        String mode = ScreenStack.of(player).mode();
        if (SCREENSAVER.equals(mode)) return true;
        return ScreenStack.of(player).top().orElse(null) instanceof Browser browser && browser.index == playingIndex(player);
    }

    /** Perl: browseplaylistindex — the browsed position, or the playing song without a Now Playing screen */
    public int browseIndex(Player player) {
        return browser(player).map(browser -> browser.index).orElseGet(() -> playingIndex(player));
    }

    /**
     * Perl: mode($client) eq 'playlist' ? browseplaylistindex : playingSongIndex — the browsed position while the Now
     * Playing screen is the current one, else the playing song
     */
    public int shownIndex(Player player) {
        return ScreenStack.of(player).top().orElse(null) instanceof Browser browser ? browser.index : playingIndex(player);
    }

    /** Perl: browseplaylistindex($client, $index) — set the browsed position of the Now Playing screen */
    public void browseIndex(Player player, int index) {
        browser(player).ifPresent(browser -> browser.index = index);
    }

    /** Perl: jump($client, $pos) — the browse position to pos (default: the playing song), if it follows the song */
    public void jump(Player player, Integer pos) {
        Optional<Browser> browser = browser(player);
        if (browser.isEmpty()) return;
        if (browser.get().followsPlaying(null)) browser.get().index = pos != null ? pos : playingIndex(player);
    }

    /** Perl: the lines of the playlist mode, also for the screensaver showing them */
    private Lines lines(Player player, boolean trans, boolean periodic) {
        return browser(player).map(browser -> browser.lines(trans, periodic))
                .orElseGet(() -> currentSongLines(player));
    }

    /**
     * Perl: playdisp — the display mode of Now Playing: toggle cycles through the playing display modes (on the
     * playing song, else it jumps there), a number selects one
     */
    public void playdisp(Player player, String arg) {
        PlayerSettings.Display.Modes playing = settings(player).display().playing();
        List<Integer> modes = playing.available();
        int current = playing.current();
        Integer pdm = current < modes.size() ? modes.get(current) : null;
        // the index of the existing display mode in the pref array
        int index = -1;
        for (int mode : modes) {
            index++;
            if (pdm != null && pdm == mode) break;
        }
        if (index != -1) pdm = index;
        if (pdm == null) pdm = 1;
        String buttonArg = arg != null ? arg : "toggle";
        if (buttonArg.equals("toggle")) {
            int count = count(player);
            if (count > 0 && showingNowPlaying(player)) pdm = (pdm + 1) % modes.size();
            else if (count > 0) browser(player).ifPresent(browser -> browser.index = playingIndex(player));
        } else if (buttonArg.matches("\\d+") && Integer.parseInt(buttonArg) < modes.size()) {
            pdm = Integer.parseInt(buttonArg);
        }
        int chosen = pdm;
        settings.update(PlayerSettings.AREA, player.id(),
                s -> s.withDisplay(s.display().withPlaying(s.display().playing().withCurrent(chosen))));
        ScreenStack.of(player).refresh();
    }

    /** The topmost Now Playing screen on the player's stack */
    private static Optional<Browser> browser(Player player) {
        return ScreenStack.of(player).all().stream().filter(Browser.class::isInstance).map(Browser.class::cast).findFirst();
    }

    // =================================================================================================================
    // Events — in the player's mailbox, where the playback publishes (Perl: _Playing, _Stream, refreshPlaylist)
    // =================================================================================================================

    /**
     * Perl: Transporter::init — $client->lines2periodic(\&currentSongLines): Now Playing on screen 2, while it shows
     * text and the player is on; given to the player's screen stack at the HELO
     */
    public Screen2Source screen2Source(Player player) {
        return new Screen2Source() {
            @Override
            public boolean showsText() {
                return settings(player).power().on()
                        && Display.of(player).map(Display::showExtendedText).orElse(false);
            }

            @Override
            public Lines lines() {
                return currentSongLines(player, true);
            }
        };
    }

    /** Perl: _Playing — refreshPlaylist (the playing song) and the new lines */
    @EventListener
    public void on(PlayerEvent.NewSong event) {
        players.of(event.playerId()).ifPresent(player -> {
            jump(player, null);
            ScreenStack.of(player).refresh();
        });
    }

    /** Perl: _Stream — refreshPlaylist (the playing song) */
    @EventListener
    public void on(PlayerEvent.StreamOpened event) {
        players.of(event.playerId()).ifPresent(player -> jump(player, null));
    }

    /** Perl: setCurrentTitle — a remote stream's new title on the display */
    @EventListener
    public void on(PlayerEvent.StreamTitleChanged event) {
        players.of(event.playerId()).ifPresent(player -> ScreenStack.of(player).refresh());
    }

    /**
     * Perl: refreshPlaylist — the screen jumps to the entry (default: the playing song); keepView: the entry it shows,
     * unless it shows the playing song (removeTrack, browseplaylistindex)
     */
    @EventListener
    public void on(PlayerEvent.PlaylistRefresh event) {
        players.of(event.playerId()).ifPresent(player -> {
            Integer index = event.index();
            if (event.keepView() && !showingNowPlaying(player)) index = browseIndex(player);
            jump(player, index);
        });
    }

    // =================================================================================================================
    // Perl: Slim::Player::Player currentSongLines, nowPlayingModeLines, textSongTime; Source::progress
    // =================================================================================================================

    /** Perl: currentSongLines — the status with the position in the queue, the playing song, the progress overlay */
    public Lines currentSongLines(Player player) {
        return currentSongLines(player, false);
    }

    /**
     * Perl: currentSongLines($client, { screen2 => $onScreen2 }) — on screen 1 with the album and artist on screen 2
     * if it shows text; on screen 2 (onScreen2) the same lines for it
     */
    private Lines currentSongLines(Player player, boolean onScreen2) {
        String line0;
        String line1;
        String overlay1 = null;
        int count = count(player);
        Display display = Display.of(player).orElse(null);
        if (count < 1) {
            line0 = translations.text(player.profile(), "NOW_PLAYING");
            line1 = translations.text(player.profile(), "NOTHING");
        } else {
            int playing = playingIndex(player);
            String position = String.format(" (%d %s %d) ", playing + 1, translations.text(player.profile(), "OUT_OF"),
                    count);
            switch (playmode(player)) {
                case "pause" -> line0 = translations.text(player.profile(), "PAUSED") + (count == 1 ? "" : position);
                case "stop" -> line0 = translations.text(player.profile(), "STOPPED") + (count == 1 ? "" : position);
                default -> {
                    line0 = translations.text(player.profile(), "PLAYING");
                    PlayerSettings stored = settings(player);
                    if (stored.audio().volume() < 0 || stored.playback().muted()) {
                        line0 += " " + translations.text(player.profile(), "LCMUTED");
                    }
                    if (count > 1) line0 += position;
                }
            }
            line1 = player.playback().map(playback -> playback.title(playing)).orElse(null);
            overlay1 = display != null ? display.symbols("notesymbol") : null;
        }
        Lines.Builder parts = Lines.builder().line0(line0).line1(line1).overlay1(overlay1);
        if (count >= 1 && display != null && !(display instanceof NoDisplay)) nowPlayingModeLines(player, display, parts);
        // add screen2 information if required
        if (!onScreen2 && display != null && display.showExtendedText()) {
            parts.screen2(count < 1 ? Lines.empty() : playingScreen2(player, playingIndex(player)));
        }
        return parts.build();
    }

    /**
     * Perl: currentSongLines — the popup for SqueezePlay: the status, the song's title, the play mode, the direction
     * of a jump (null: none) and whether the song is a stream; on an empty queue the lines (Perl: $parts->{'jive'} =
     * $jive || \@lines). Without icon-id/icon, the cover of the song
     * SqueezePlay shows no image with this popup.
     */
    public Popup currentSongPopup(Player player, Popup.Jump jump) {
        if (count(player) < 1) {
            return new Popup.Text(List.of(translations.text(player.profile(), "NOW_PLAYING"),
                    translations.text(player.profile(), "NOTHING")));
        }
        PlayerStatus.Mode mode = PlayerStatus.Mode.valueOf(playmode(player).toUpperCase(Locale.ROOT));
        String status = translations.text(player.profile(), switch (mode) {
            case PAUSE -> "PAUSED";
            case STOP -> "STOPPED";
            case PLAY -> "PLAYING";
        });
        int playing = playingIndex(player);
        Playback playback = player.playback().orElseThrow();
        return new Popup.Status(status, playback.playable(playing).map(Playable::title).orElse(null), mode, jump,
                playback.item(playing) instanceof RemoteEntry);
    }

    /**
     * Perl: currentSongLines — screen 2 of the playing song: album and artist; of a stream the name of its entry (the
     * station) while screen 1 shows another title
     */
    private Lines playingScreen2(Player player, int index) {
        Playback playback = player.playback().orElse(null);
        if (playback == null) return Lines.empty();
        if (playback.item(index) instanceof RemoteEntry remote) {
            String name = playback.remoteTitle(remote);
            if (!Objects.equals(playback.title(index), name) && !isUrl(name)) return Lines.builder().line1(name).build();
        }
        return albumAndArtist(playback, index);
    }

    /** Perl: Buttons::Playlist lines — screen 2 of a browsed entry: album and artist */
    private static Lines browsedScreen2(Player player, int index) {
        return player.playback().map(playback -> albumAndArtist(playback, index)).orElseGet(Lines::empty);
    }

    /** The album and artist of a library track, or the ones the stream of a remote entry tells */
    private static Lines albumAndArtist(Playback playback, int index) {
        if (playback.item(index) instanceof RemoteEntry remote) {
            return playback.remoteMetadata(remote)
                    .map(told -> Lines.builder().line0(told.album()).line1(told.artist()).build())
                    .orElseGet(Lines::empty);
        }
        return albumAndArtist(playback.track(index, true));
    }

    /** Perl: displayText($client, $track, 'ALBUM'), displayText($client, $track, 'ARTIST') — Track album, artist */
    private static Lines albumAndArtist(Track track) {
        if (track == null) return Lines.empty();
        return Lines.builder()
                .line0(track.getAlbum() != null ? track.getAlbum().getTitle() : null)
                .line1(track.getPrimaryArtist() != null ? track.getPrimaryArtist().getName() : null)
                .build();
    }

    /** Perl: Slim::Music::Info::isURL — a scheme and :// */
    private static boolean isUrl(String text) {
        return text != null && text.matches("[a-zA-Z][a-zA-Z0-9+.-]*://.*");
    }

    /**
     * Perl: nowPlayingModeLines — "misnamed, it adds in the progress overlay only": the song time, the clock or the
     * buffer fullness at the right of line 1 and the progress bar between line 1 and the time, as the playing display
     * mode chooses
     */
    private void nowPlayingModeLines(Player player, Display display, Lines.Builder parts) {
        PlayerSettings.Display.Modes playing = settings(player).display().playing();
        int mode = playing.current() < playing.available().size() ? playing.available().get(playing.current()) : 1;
        List<DisplayMode> modes = display.modes();
        if (mode < 0 || mode >= modes.size()) return;
        DisplayMode options = modes.get(mode);
        int showBar = duration(player) == 0 ? 0 : options.bar();
        int showTime = options.secs();
        boolean showFullness = options.fullness();
        boolean showClock = options.clock();
        // Perl: $client->usage() — how full the decode buffer is
        double fraction = showFullness ? StreamDevice.of(player).map(StreamDevice::bufferUsage).orElse(0.0)
                : showBar != 0 ? progress(player) : 0;
        String songtime = "";
        if (showFullness) songtime = " " + (int) (fraction * 100 + 0.5) + "%";
        else if (showTime != 0) songtime = " " + textSongTime(player, showTime < 0);
        // show the current time in the format defined for datetime screensaver (Perl: $client->timeF)
        else if (showClock) songtime = " " + dateFormats.time(null,
                settings(player).screenSavers().clock().timeFormat().orElse(null), false);
        String overlay = showTime != 0 || showFullness || showClock ? songtime : null;
        if (showBar != 0) {
            // show both the bar and the time
            int leftLength = display.measureText(parts.build().line0, 1);
            int barlen = display.displayWidth() - leftLength - display.measureText(overlay, 1, 2);
            overlay = display.progressBar(barlen, fraction, showBar < 0) + songtime;
        }
        if (overlay != null) parts.overlay0(overlay);
    }

    /** Perl: Source::progress — the part of the playing song that has been played */
    private double progress(Player player) {
        if (playmode(player).equals("stop")) return 0;
        double duration = duration(player);
        return duration == 0 ? 0 : elapsed(player) / duration;
    }

    /** Perl: textSongTime — elapsed (or remaining) time as [h:]mm:ss */
    private String textSongTime(Player player, boolean remaining) {
        double duration = duration(player);
        double delta = playmode(player).equals("stop") ? 0 : elapsed(player);
        if (duration != 0 && delta > duration) delta = duration;
        String sign = "";
        if (remaining && duration != 0) {
            delta = duration - delta;
            sign = "-";
        }
        int hrs = (int) (delta / 3600);
        int min = (int) ((delta - hrs * 3600) / 60);
        int sec = (int) (delta - (hrs * 3600 + min * 60));
        return hrs != 0 ? String.format("%s%d:%02d:%02d", sign, hrs, min, sec) : String.format("%s%02d:%02d", sign, min, sec);
    }

    // =================================================================================================================
    // The player's state
    // =================================================================================================================

    private PlayerSettings settings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }

    /** Perl: Source::playmode — "stop" while the player is off */
    private String playmode(Player player) {
        Playback playback = player.playback().orElse(null);
        if (playback == null || !settings(player).power().on() || playback.isStopped()) return "stop";
        return playback.isPaused() ? "pause" : "play";
    }

    private static int count(Player player) {
        return player.playback().map(Playback::count).orElse(0);
    }

    private static int playingIndex(Player player) {
        return player.playback().map(Playback::playingSongIndex).orElse(0);
    }

    private static double duration(Player player) {
        return player.playback().map(Playback::playingSongDuration).orElse(0.0);
    }

    private static double elapsed(Player player) {
        return player.playback().map(Playback::playingSongElapsed).orElse(0.0);
    }

    // =================================================================================================================
    // The screen — Perl: Slim::Buttons::Playlist
    // =================================================================================================================

    private final class Browser implements Screen {

        private final Player player;
        private final Scroll scroll = new Scroll();
        private final NumberScroll numberScroll =
                new NumberScroll(() -> store.get(ServerSettings.AREA).text().messageDuration());
        /** Perl: modeParam listIndex — the browsed position */
        private int index;
        /** Perl: modeParam showingnowplaying — the screen follows the playing song */
        private boolean following;

        Browser(Player player) {
            this.player = player;
            this.index = playingIndex(player);
        }

        @Override
        public String name() {
            return NAME;
        }

        /** Perl: setMode — jump to the playing song (not when popping back), then the lines */
        @Override
        public void entered(Move how) {
            if (how == Move.PUSH) jump(player, null);
            followsPlaying(null);
            draw(lines(true, false), how == Move.PUSH ? Transition.PUSH_LEFT : Transition.PUSH_RIGHT);
        }

        /** Perl: modeUpdateInterval 1 */
        @Override
        public Duration updateInterval() {
            return Duration.ofSeconds(1);
        }

        /** Perl: modeParam('screen2', 'playlist') — this mode can use screen2 */
        @Override
        public Screen2 screen2() {
            return Screen2.OWN;
        }

        /** Perl: _periodicUpdate — the lines, unless browsing while an animation runs */
        @Override
        public void draw() {
            Lines lines = lines(false, true);
            if (lines != null) draw(lines, Transition.CUT);
        }

        private void update() {
            draw(lines(false, false), Transition.CUT);
        }

        /** Perl: 'numberScroll' — an unsorted jump in the queue; a deliberate move, so not locked to the playing song */
        private void numberScroll(int digit) {
            index = numberScroll.index(digit, count(player), null);
            followsPlaying(false);
            update();
        }

        /** Perl: favorites_add in the playlist mode — the browsed song */
        @Override
        public Optional<Playable> item() {
            return player.playback().flatMap(playback -> playback.playable(index));
        }

        private void draw(Lines lines, Transition transition) {
            Display.of(player).ifPresent(display -> display.update(Lines.builder()
                    .line0(lines.line0).overlay0(lines.overlay0).line1(lines.line1).overlay1(lines.overlay1)
                    .screen2(lines.screen2).transition(transition).build()));
        }

        /**
         * Perl: playlistNowPlaying($client, $wasshowing) — whether it shows or showed the playing song; a deliberate
         * move (wasshowing false) is not locked onto the playing song
         */
        boolean followsPlaying(Boolean wasShowing) {
            boolean nowShowing = showingNowPlaying(player);
            boolean was = wasShowing != null ? wasShowing : following;
            if (ScreenStack.of(player).top().orElse(null) == this) {
                // make sure the index stays at the playing song
                if (was && !nowShowing) index = playingIndex(player);
            } else if (nowShowing && !was) {
                index = playingIndex(player);
            }
            following = nowShowing || was;
            return following;
        }

        /** Perl: %functions of Slim::Buttons::Playlist */
        @Override
        public boolean button(String function) {
            int underscore = function.indexOf('_');
            String base = underscore > 0 ? function.substring(0, underscore) : function;
            String arg = underscore > 0 ? function.substring(underscore + 1) : null;
            switch (base) {
                case "playdisp" -> playdisp(player, arg);
                case "up" -> move(-1, arg);
                case "down" -> move(1, arg);
                case "left" -> ScreenStack.of(player).popRight();
                case "right" -> trackInfo();
                case "add" -> remove();
                case "play" -> play();
                case "numberScroll" -> {
                    if (arg == null || !arg.matches("[0-9]")) return false;
                    numberScroll(Integer.parseInt(arg));
                }
                default -> {
                    // TODO Perl: 'knob' (knobListPos, the knob position of a Transporter)
                    return false;
                }
            }
            return true;
        }

        /** Perl: 'up', 'down' — $inc from the argument (a number), else 1; no bump while repeating */
        private void move(int dir, String arg) {
            boolean repeating = "repeat".equals(arg);
            int count = count(player);
            if (count < 2) {
                if (!repeating) Display.of(player).ifPresent(display -> {
                    if (dir < 0) display.bumpUp();
                    else display.bumpDown();
                });
                return;
            }
            int inc = arg != null && arg.matches("\\d+") ? Integer.parseInt(arg) : 1;
            int position = scroll.scroll(dir * inc, count, index, IrState.of(player));
            if (position == index) return;
            index = position;
            followsPlaying(false);
            draw(lines(true, false), dir < 0 ? Transition.PUSH_UP : Transition.PUSH_DOWN);
        }

        /** Perl: 'right' — the track info of the browsed entry (the mode trackinfo) */
        private void trackInfo() {
            Playback playback = player.playback().orElse(null);
            if (playback == null || playback.count() < 1) {
                Display.of(player).ifPresent(Display::bumpRight);
                return;
            }
            TrackInfoOpener opener = directTrackInfo != null ? directTrackInfo
                    : trackInfoProvider != null ? trackInfoProvider.getIfAvailable() : null;
            Optional<Screen> info = opener != null ? opener.queuedTrackInfo(player, index) : Optional.empty();
            info.ifPresentOrElse(ScreenStack.of(player)::push,
                    () -> Display.of(player).ifPresent(Display::bumpRight));
        }

        /** Perl: 'add' — the rec button deletes the browsed entry */
        private void remove() {
            Playback playback = player.playback().orElse(null);
            if (playback == null || playback.count() < 1) return;
            String title = playback.standardTitle(index);
            control.execute(player.id(), new PlayerCommand.Delete(index));
            // TODO Perl: { 'firstline' => 1 } — only the first line on a one line display
            // Perl: no update — the screen follows when the message ends (endAnimation); the lines of the shorter
            // queue already answer the display query (Perl: curLines evaluates the lines function)
            Display.of(player).ifPresent(display -> {
                display.showBriefly(DisplayParts.of(translations.text(player.profile(), "REMOVING_FROM_PLAYLIST"),
                        title), 0);
                display.setCurLines(lines(false, false));
            });
        }

        /** Perl: 'play' — on the playing song pause toggles a paused player; else jump to the browsed entry */
        private void play() {
            if (showingNowPlaying(player) && playmode(player).equals("pause")) {
                control.execute(player.id(), new PlayerCommand.Pause(null));
            } else {
                control.execute(player.id(), new PlayerCommand.Jump(index, false, false));
            }
            update();
        }

        /** Perl: lines — the playing song, or the browsed entry of the queue */
        Lines lines(boolean trans, boolean periodic) {
            Display display = Display.of(player).orElse(null);
            if (showingNowPlaying(player) || count(player) < 1) return currentSongLines(player);
            if (periodic && display != null && display.animating()) return null;
            if (index + 1 > count(player)) index = count(player) - 1;
            String overlay0 = trans || settings(player).display().alwaysShowCount()
                    ? " " + (index + 1) + " " + translations.text(player.profile(), "OUT_OF") + " " + count(player)
                            : null;
            String title = player.playback().map(playback -> playback.title(index)).orElse(null);
            Lines.Builder parts = Lines.builder().line0(translations.text(player.profile(),
                    "CURRENT_PLAYLIST")).overlay0(overlay0)
                    .line1(title).overlay1(display != null ? display.symbols("notesymbol") : null);
            if (display != null && display.showExtendedText()) parts.screen2(browsedScreen2(player, index));
            return parts.build();
        }
    }

    /**
     * Perl: Slim::Buttons::ScreenSaver setMode and %functions — the lines of Now Playing every second; a button takes
     * it down ('done'), passing the button on if asked; 'playdisp' changes the display mode of the playing song
     */
    private final class JumpBack implements Screen {

        private final Player player;

        JumpBack(Player player) {
            this.player = player;
        }

        @Override
        public String name() {
            return SCREENSAVER;
        }

        @Override
        public void entered(Move how) {
            Lines lines = lines(player, true, false);
            Display.of(player).ifPresent(display -> display.update(lines));
        }

        /** Perl: modeUpdateInterval 1 */
        @Override
        public Duration updateInterval() {
            return Duration.ofSeconds(1);
        }

        /** Perl: modeParam('screen2', 'screensaver') — the lines of Now Playing bring their screen 2 */
        @Override
        public Screen2 screen2() {
            return Screen2.OWN;
        }

        @Override
        public void draw() {
            Lines lines = lines(player, false, true);
            Display.of(player).ifPresent(display -> display.update(lines));
        }

        @Override
        public boolean button(String function) {
            int underscore = function.indexOf('_');
            String base = underscore > 0 ? function.substring(0, underscore) : function;
            String arg = underscore > 0 ? function.substring(underscore + 1) : null;
            switch (base) {
                case "playdisp" -> playdisp(player, arg);
                case "done" -> {
                    ScreenStack.of(player).goBack();
                    // pass along ir code to new mode if requested; passbackplaylist only if exposed mode is playlist
                    if ("passback".equals(arg)
                            || ("passbackplaylist".equals(arg) && NAME.equals(ScreenStack.of(player).mode())))
                        buttons.resendButton(player);
                }
                default -> {
                    return false;
                }
            }
            return true;
        }
    }
}
