package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;

import java.time.Duration;
import java.util.List;

/**
 * A command to a player, executed by {@link PlayerControl} in the player's mailbox.
 * The LMS forms of the commands (["pause", "1"], ["mixer", "volume", "+5"] …) are translated by control.
 */
public sealed interface PlayerCommand {

    /**
     * Perl: play — resume if paused, else start the current entry if stopped
     *
     * @param fadeIn seconds the volume fades in (Perl: _fadein), null: the player's own (fadeInDuration, short fade)
     */
    record Play(Double fadeIn) implements PlayerCommand {
        public Play() {
            this(null);
        }
    }

    /**
     * Perl: pause — true pauses, false resumes, null toggles
     *
     * @param fadeIn seconds the volume fades in when it resumes (Perl: _fadein), null: the player's own
     */
    record Pause(Boolean pause, Double fadeIn) implements PlayerCommand {
        public Pause(Boolean pause) {
            this(pause, null);
        }
    }

    /** Perl: stop */
    record Stop() implements PlayerCommand {}

    /** Perl: time — to a position in the playing song, or by seconds relative to the current one */
    record Seek(double seconds, boolean relative) implements PlayerCommand {}

    /** Perl: mixer volume — 0..100, or a change of the current volume if relative */
    record SetVolume(int value, boolean relative) implements PlayerCommand {}

    /**
     * Perl: mixer bass/treble/pitch/stereoxl — a value, or a change of the current one if relative; beyond the range
     * of the device it becomes the end of the range
     */
    record SetMixer(MixerControl control, int value, boolean relative) implements PlayerCommand {}

    /** Perl: mixer muting — true mutes, false unmutes, null toggles */
    record SetMuting(Boolean mute) implements PlayerCommand {}

    /** Perl: power — true on, false off, null toggles; noPlay: do not resume on power on */
    record SetPower(Boolean on, boolean noPlay) implements PlayerCommand {}

    /** Perl: sleep — power off after the time, zero cancels */
    record Sleep(Duration after) implements PlayerCommand {}

    /**
     * Perl: Jive.pm endOfTrackSleepCommand — while playing, sleep for what is left of the playing song (nothing to do
     * if it does not play; a stream without a duration cancels the sleep timer, as Perl's sleep with a negative time)
     */
    record SleepEndOfTrack() implements PlayerCommand {}

    /** Perl: name — the player gets this name (Commands nameCommand, the client pref playername) */
    record SetName(String name) implements PlayerCommand {}

    /**
     * A command of a controller with its sequence numbers (Perl: mixerCommand and powerCommand — seq_no of a
     * SqueezePlay, kept by the player; controllerSequenceId/Number, used by the gain frame of this command only)
     */
    record FromController(PlayerCommand command, Integer seqNo, String controllerSequenceId,
                          Integer controllerSequenceNumber) implements PlayerCommand {}

    /** A part of the server that gives commands itself (Perl: $request->source) */
    enum Source {
        /** the alarm clock (Perl: 'ALARM') */
        ALARM,
        /** Random Mix (Perl: 'PLUGIN_RANDOMPLAY') */
        RANDOM_MIX,
        /** a plugin synchronizing an external playback source */
        PLUGIN
    }

    /**
     * A command a part of the server gives itself, not the user (Perl: $request->source) — the
     * {@link CommandListener}s tell it from the user's: the alarm's own pause does not end the alarm
     */
    record Internal(Source source, PlayerCommand command) implements PlayerCommand {}

    /**
     * Perl: playlist index/jump — to the entry at the position, or by entries relative to the playing one (+1 is the
     * next song, +0 and -1 of a single entry restart it); noPlay: only select it if stopped; fadeIn: seconds the
     * volume fades in (Perl: _fadein), null if not
     */
    record Jump(int index, boolean relative, boolean noPlay, Double fadeIn) implements PlayerCommand {
        public Jump(int index, boolean relative, boolean noPlay) {
            this(index, relative, noPlay, null);
        }
    }

    /** Perl: playlist delete — the entry at the position in playing order */
    record Delete(int index) implements PlayerCommand {}

    /**
     * Perl: playlist zap — the entry at the position in playing order (null: the playing one) leaves the queue and is
     * appended to the saved playlist of this name (Zapped Songs, in the language of the player)
     */
    record Zap(Integer index, String playlist) implements PlayerCommand {}

    /** Perl: playlist move — the entry at the position to another position, in playing order */
    record Move(int from, int to) implements PlayerCommand {}

    /** Perl: playlist clear */
    record Clear() implements PlayerCommand {}

    /** Perl: playlist shuffle — 0 off, 1 by track, 2 by album; null goes to the next mode */
    record SetShuffle(Integer mode) implements PlayerCommand {}

    /** Perl: playlist repeat — 0 off, 1 song, 2 playlist; null goes to the next mode */
    record SetRepeat(Integer mode) implements PlayerCommand {}

    /**
     * Where the entries of {@link Load}, {@link Add} and {@link Insert} come from. The LMS has two ways to change the
     * queue by a list of entries; they differ in details, which are kept.
     */
    enum Origin {
        /** Perl: playlistXtracksCommand — tracks of the library (ids, a search, a saved playlist) */
        LIBRARY,
        /** Perl: playlistXitemCommand — an item given by URL or path (song, folder, playlist file, stream) */
        ITEM
    }

    /**
     * Perl: playlist loadtracks/playtracks (LIBRARY) and playlist play/load/resume (ITEM) — the queue gets the entries
     * and plays from the start.
     * <ul>
     * <li>LIBRARY: start is the entry of the items to play first; with shuffle it also comes first in the shuffled
     * order (bug 14662). null starts at the first in playing order, or where the saved playlist was left (#CURTRACK,
     * bug 1582).</li>
     * <li>ITEM: start is a position in playing order, null only loads. noPlay only selects it. Loading the one song
     * that already plays alone continues it (bug 14760).</li>
     * </ul>
     *
     * @param savedPlaylist the saved playlist the entries are (LIBRARY only), else null
     * @param fadeIn        seconds the volume fades in when it starts (Perl: _fadein of the jump), null if not
     */
    record Load(List<QueueItem> items, Integer start, Track savedPlaylist, boolean noPlay, Origin origin,
                Double fadeIn) implements PlayerCommand {
        public Load {
            items = List.copyOf(items);
        }

        public Load(List<QueueItem> items, Integer start, Track savedPlaylist, boolean noPlay, Origin origin) {
            this(items, start, savedPlaylist, noPlay, origin, null);
        }
    }

    /**
     * Perl: playlist addtracks (LIBRARY), playlist add/append (ITEM) — appends the entries. With shuffle LIBRARY keeps
     * the playing song first, ITEM only while it plays or is paused; ITEM forgets the loaded saved playlist.
     */
    record Add(List<QueueItem> items, Origin origin) implements PlayerCommand {
        public Add {
            items = List.copyOf(items);
        }
    }

    /** Perl: playlist inserttracks (LIBRARY), playlist insert/insertlist (ITEM) — the entries play next */
    record Insert(List<QueueItem> items, Origin origin) implements PlayerCommand {
        public Insert {
            items = List.copyOf(items);
        }
    }

    /**
     * The queue back as in the snapshot, at its position without playing (the end of the alarm sound's preview; Perl:
     * playlist resume of the saved temporary playlist with noplay)
     */
    record RestoreQueue(Playback.Snapshot snapshot) implements PlayerCommand {}

    /**
     * The play queue was saved as the playlist and is it now (loaded, not modified), unless the playlist is untitled
     * (Perl: playlistSaveCommand). ifSameTracks: only if no playlist is loaded and the queue has the tracks of the
     * playlist (Perl: playlistsRenameCommand, "check whether we're saving the current player's track queue as a
     * playlist"); otherwise it is not done.
     */
    record MarkSaved(Track playlist, boolean ifSameTracks) implements PlayerCommand {}

    /** Perl: playlist deletetracks — removes every entry with the URL of one of the items */
    record Remove(List<QueueItem> items) implements PlayerCommand {
        public Remove {
            items = List.copyOf(items);
        }
    }
}
