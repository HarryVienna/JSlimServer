package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;

import java.time.Duration;
import java.util.List;

/**
 * What the controllers (SqueezePlay, over displaystatus) show with a brief message (Perl: $parts->{jive}). The core
 * says what the popup is; the format the controllers get is built in control (JivePopups).
 *
 * <p>Three cases a message can have: no popup of its own, the controllers get the message's lines
 * ({@link #FROM_LINES}, Perl: no jive key); nothing to the controllers ({@link #NONE}, Perl: jive => undef); or a
 * popup of its own (the other types).
 */
public sealed interface Popup {

    /** No popup of its own: the controllers get the lines of the message with its duration (Perl: no jive key) */
    Popup FROM_LINES = new FromLines();

    /** Nothing to the controllers, the message shows on the player's display only (Perl: jive => undef) */
    Popup NONE = new None();

    /** @see #FROM_LINES */
    record FromLines() implements Popup {}

    /** @see #NONE */
    record None() implements Popup {}

    /**
     * A box with lines of text (Perl: jive => [ lines ], or { text => [ … ] } without a type)
     *
     * @param lines the lines; a null line shows empty
     */
    record Text(List<String> lines) implements Popup {}

    /**
     * A box with lines of text, the popup of something that was done or went wrong (Perl: type popupplay)
     *
     * @param lines    the lines; a null line shows empty
     * @param duration how long it shows; zero: as long as the controller shows a popup
     */
    record Play(List<String> lines, Duration duration) implements Popup {
        public Play(List<String> lines) {
            this(lines, Duration.ZERO);
        }
    }

    /**
     * The status of the stream in the title line of Now Playing (Perl: type song)
     *
     * @param lines    the status and the title (empty: the title stays)
     * @param duration how long it shows
     */
    record Song(List<String> lines, Duration duration) implements Popup {}

    /**
     * What the player does now, after a pause, a resume, a stop or a jump — as an icon (Perl: currentSongLines, type
     * icon with play-mode)
     *
     * @param status the status (Playing, Paused, Stopped)
     * @param title  the title of the playing song; null: none
     * @param mode   what the player does
     * @param jump   the direction of the jump the icon shows; null: none, the icon of the mode
     * @param remote whether the song is a stream
     */
    record Status(String status, String title, PlayerStatus.Mode mode, Jump jump, boolean remote) implements Popup {}

    /** The direction of a jump (Perl: jiveIconStyle fwd, rew) */
    enum Jump { FWD, REW }

    /** An icon for a setting of the player (Perl: type icon with a style) */
    sealed interface Icon extends Popup {}

    /**
     * The repeat mode, with its name
     *
     * @param mode the mode now
     * @param line its name
     */
    record Repeat(PlayerSettings.Repeat mode, String line) implements Icon {}

    /**
     * The shuffle mode, with its name
     *
     * @param mode the mode now
     * @param line its name
     */
    record Shuffle(PlayerSettings.Shuffle mode, String line) implements Icon {}

    /**
     * The sleep time just set; for a time the controllers have no icon for, its text
     *
     * @param remaining the time until the player sleeps; zero: sleep cancelled
     * @param text      the time as text (Perl: prettySleepTime)
     */
    record Sleep(Duration remaining, String text) implements Icon {}

    /** The line in was plugged in */
    record LineIn() implements Icon {}

    /**
     * Entries were added to the playlist or to the favorites: two lines with a badge and the entries' image (Perl:
     * type mixed)
     *
     * @param line    what was done
     * @param subline the title of what was added; null: none
     * @param badge   which badge goes with the image
     * @param image   the image of what was added (a URL or a path on the server, or a coverid); null: none
     */
    record Added(String line, String subline, Badge badge, String image) implements Popup {}

    /** The badge of an {@link Added} popup */
    enum Badge { PLAYLIST, FAVORITE }
}
