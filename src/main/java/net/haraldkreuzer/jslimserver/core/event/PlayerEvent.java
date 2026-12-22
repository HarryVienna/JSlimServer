package net.haraldkreuzer.jslimserver.core.event;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.event.PlaybackMessage;

import java.time.Duration;

/**
 * A change of one player, identified by its id. Published in the player's mailbox.
 */
public sealed interface PlayerEvent {

    PlayerId playerId();

    /** A new player connected (Perl: client new). */
    record Connected(PlayerId playerId) implements PlayerEvent {}

    /**
     * A cable went into or out of the line in or the line out (Perl: Boom::lineInOutStatus — the notifications
     * lios, lios linein, lios lineout)
     *
     * @param state bit 0 the line in, bit 1 the line out
     */
    record LineInOutChanged(PlayerId playerId, int state, boolean lineInChanged, boolean lineOutChanged)
            implements PlayerEvent {}

    /**
     * The line in was handled after its cable went in or out — played or taken from the queue (Perl: the end of
     * LineIn::Plugin::_liosCallback, Slim::Buttons::Home::updateMenu): the display's home menu shows Line In or not.
     * SqueezePlay's menu and popup come earlier, with {@link LineInOutChanged} (Perl: lineInItem).
     */
    record LineInPlugged(PlayerId playerId, boolean connected) implements PlayerEvent {}

    /**
     * The line out got its first cable, its mode was not set and is now headphones (Perl: Boom::lineInOutStatus "ask
     * what out mode to use if user is plugging in for the first time"): the display asks for the mode
     */
    record LineOutFirstPlugged(PlayerId playerId) implements PlayerEvent {}

    /** The server forgot a player that stayed disconnected, or was told to (Perl: client forget). */
    record Forgotten(PlayerId playerId) implements PlayerEvent {}

    /** A known player connected again (Perl: client reconnect). */
    record Reconnected(PlayerId playerId) implements PlayerEvent {}

    /** The connection to the player is gone (Perl: client disconnect). */
    record Disconnected(PlayerId playerId) implements PlayerEvent {}

    /** Perl: power */
    record PowerChanged(PlayerId playerId, boolean on) implements PlayerEvent {}

    /** No key pressed for the screensaver timeout, or a key pressed again (Perl: ScreenSaver screenSaver, wakeup) */
    record IdleChanged(PlayerId playerId, boolean idle) implements PlayerEvent {}

    /** Perl: mixer volume — 0..100, negative while muted */
    record VolumeChanged(PlayerId playerId, int volume) implements PlayerEvent {}

    /** Perl: mixer muting */
    record MutingChanged(PlayerId playerId, boolean muted) implements PlayerEvent {}

    /** Perl: playlist stop, playlist pause 1 / 0 */
    record PlaybackStateChanged(PlayerId playerId, Playback state) implements PlayerEvent {}

    enum Playback { PLAYING, PAUSED, STOPPED }

    /**
     * A paused song was set to a new position, from which it plays when it resumes (Perl: _JumpPaused). No stream
     * starts, so no other event tells it; a seek while playing restarts the stream (StreamOpened, NewSong).
     */
    record SeekedWhilePaused(PlayerId playerId, double seconds) implements PlayerEvent {}

    /** A song started playing (Perl: playlist newsong) — index is its position in the play queue. */
    record NewSong(PlayerId playerId, int index) implements PlayerEvent {}

    /** The last song of the play queue played to its end and nothing repeats; the playback stopped by itself. */
    record QueueFinished(PlayerId playerId) implements PlayerEvent {}

    /** The stream of a song was opened (Perl: playlist open). */
    record StreamOpened(PlayerId playerId, String url) implements PlayerEvent {}

    /** A remote stream has a new title (ICY StreamTitle; Perl: playlist newsong <title>). */
    record StreamTitleChanged(PlayerId playerId, String title) implements PlayerEvent {}

    /** Entries of the play queue were added, removed, moved or reordered (Perl: playlist load_done, add, delete …). */
    record PlaylistChanged(PlayerId playerId) implements PlayerEvent {}

    /**
     * The play queue was saved as the playlist (Perl: playlist save, and playlists rename of a queue with the tracks
     * of the playlist); unless untitled it is the loaded playlist now (playlist_name in status).
     */
    record PlaylistSaved(PlayerId playerId, long playlistId) implements PlayerEvent {}

    /**
     * The saved playlist loaded on the player was renamed (playlist_name the new name) or deleted (none) — Perl:
     * playlistsRenameCommand, playlistsDeleteCommand, "tell clients to pick up the new name".
     * The status push goes to every player that had the playlist loaded; Perl
     * pushes only to the player of the request (its general notification of a command).
     */
    record LoadedPlaylistChanged(PlayerId playerId) implements PlayerEvent {}

    /**
     * Perl: refreshPlaylist — the playlist screen of an old player shows the entry at index (null: the playing song);
     * keepView: the entry the screen shows now, unless it shows the playing song (removeTrack, browseplaylistindex)
     */
    record PlaylistRefresh(PlayerId playerId, Integer index, boolean keepView) implements PlayerEvent {}

    /**
     * A code no remote of the player knows (Perl: unknownir &lt;ircode&gt; &lt;time&gt;) — e.g. for teaching a
     * foreign remote
     */
    record UnknownIr(PlayerId playerId, String code, double time) implements PlayerEvent {}

    /** Perl: alarm sound <id> — an alarm sounds */
    record AlarmSounded(PlayerId playerId, String alarmId) implements PlayerEvent {}

    /** Perl: alarm snooze <id> */
    record AlarmSnoozed(PlayerId playerId, String alarmId) implements PlayerEvent {}

    /** Perl: alarm snooze_end <id> */
    record AlarmSnoozeEnded(PlayerId playerId, String alarmId) implements PlayerEvent {}

    /** Perl: alarm end <id> — the alarm was stopped, by the user or by its timeout */
    record AlarmEnded(PlayerId playerId, String alarmId) implements PlayerEvent {}

    /** Perl: alarm _cmd (bug 15755) — the next alarm of the player was planned anew */
    record AlarmsScheduled(PlayerId playerId) implements PlayerEvent {}

    /** Perl: playlist shuffle — 0 off, 1 by track, 2 by album */
    record ShuffleChanged(PlayerId playerId, int mode) implements PlayerEvent {}

    /** Perl: playlist repeat — 0 off, 1 song, 2 playlist */
    record RepeatChanged(PlayerId playerId, int mode) implements PlayerEvent {}

    /** Perl: sleep — the time until the player powers off, zero when cancelled. */
    record SleepChanged(PlayerId playerId, Duration remaining) implements PlayerEvent {}

    /**
     * A message of the playback for the player's display (Perl: _playersMessage — now playing, getting stream info,
     * retrying, an error); error is the string token of {@link PlaybackMessage#ERROR}, else null; index: the song's
     * position in the queue (its title is the second line); duration: how long it shows. No status push, like Perl.
     */
    record Message(PlayerId playerId, PlaybackMessage message, String error, int index, Duration duration)
            implements PlayerEvent {}

    /**
     * A command changed the player's state, which shows briefly (Perl: playcontrolCommand and playlistJumpCommand —
     * showBriefly(currentSongLines)): a pause, a resume or a stop, or a jump (jump). style: the icon of the popup after
     * a jump (null: the play mode); popup: false without the popup for SqueezePlay (Perl: _suppressShowBriefly, the
     * pause of powering off)
     */
    record StatusShown(PlayerId playerId, boolean jump, IconStyle style, boolean popup) implements PlayerEvent {

        /** Perl: jiveIconStyle — fwd after +1, rew after -1 and a restart of the song */
        public enum IconStyle { FWD, REW }
    }

    /**
     * How full the player's buffer is while a stream buffers or rebuffers, every 0.3 s for the display (Perl:
     * Player::_buffering). started: when the buffering began (epoch seconds; the display shows it only on Now Playing
     * or if no button came since); title: the song's.
     */
    record Buffering(PlayerId playerId, Stage stage, int percent, String title, double started) implements PlayerEvent {

        /**
         * CONNECTING (0 % of a first buffering), BUFFERING, REBUFFERING with their percent; FAILED: rebuffering gave up
         * after 30 s and restarts; DONE: the buffer is full or the buffering ended — the screen is drawn again
         */
        public enum Stage { CONNECTING, BUFFERING, REBUFFERING, FAILED, DONE }
    }
}
