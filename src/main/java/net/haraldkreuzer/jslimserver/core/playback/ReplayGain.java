package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;

import java.util.function.IntFunction;

/**
 * Perl: Slim::Player::ReplayGain — the gain in dB the player applies to a song (strm 's', replay_gain), from the
 * player's replay gain mode and the tags of the song and its album.
 */
public final class ReplayGain {

    /** Perl: replayGainMode — 0 off, 1 track, 2 album, 3 smart (album gain while the album plays in order) */
    public static final int OFF = 0, TRACK = 1, ALBUM = 2, SMART = 3;

    private ReplayGain() {
    }

    /**
     * Perl: fetchGainMode — the gain in dB, null for none (the player plays as it is). 0 dB where Perl returns 0: a
     * library song without a track or an album to read from.
     *
     * @param mode       the player's replay gain mode (OFF … SMART)
     * @param remoteGain the player pref remoteReplayGain — the gain of a remote stream without one of its own
     * @param song       the song to play
     * @param trackAt    the library track at a position of the play queue in playing order, null for none
     * @param count      the number of entries of the play queue
     * @param repeat     the repeat mode: 0 off, 1 song, 2 playlist
     */
    public static Double gain(int mode, double remoteGain, Song song, IntFunction<Track> trackAt, int count,
                              int repeat) {
        if (mode == OFF) return null;
        Track track = song.getTrack();
        // Perl: only support track gain for remote streams (a remote entry has no track: the pref)
        if (song.isRemote()) return remoteGain;
        if (track == null) return 0.0;
        if (mode == TRACK) return preventClipping(value(track.getReplayGain()), value(track.getReplayPeak()));
        Album album = track.getAlbum();
        if (album == null) return 0.0;
        if (mode == ALBUM) return preventClipping(value(album.getReplayGain()), value(album.getReplayPeak()));
        // Perl: mode 3 — the album gain while the neighbour in playing order is the album's previous or next track
        if (album.getReplayGain() != null
                && (albumMatch(song.getIndex(), -1, trackAt, count, repeat)
                    || albumMatch(song.getIndex(), 1, trackAt, count, repeat))) {
            return preventClipping(value(album.getReplayGain()), value(album.getReplayPeak()));
        }
        return preventClipping(value(track.getReplayGain()), value(track.getReplayPeak()));
    }

    /**
     * Perl: Squeezebox.pm transitionSmart — no transition when the queue has fewer than 2 entries or the song follows
     * the previous one on its album. Unlike the LMS 8.3.0, which also looks at the next entry: the transition lies
     * between the previous song and this one, so the first song of the next album gets it (as in the LMS 9.2, #1722).
     */
    public static boolean suppressTransition(int index, IntFunction<Track> trackAt, int count, int repeat) {
        return count < 2 || albumMatch(index, -1, trackAt, count, repeat);
    }

    /**
     * Perl: trackAlbumMatch, findTracksByIndex — the song and the entry {@code offset} away are tracks of one album
     * whose track numbers differ by the offset. Over the end of the queue only with repeat (to the other end).
     */
    static boolean albumMatch(int index, int offset, IntFunction<Track> trackAt, int count, int repeat) {
        if (count <= 1 || repeat == 1) return false;
        int compare = index + offset;
        if (compare < 0 || compare >= count) {
            if (repeat == 0) return false;
            compare = Math.floorMod(compare, count);
        }
        Track current = trackAt.apply(index);
        Track other = trackAt.apply(compare);
        if (current == null || other == null || current.getAlbum() == null || other.getAlbum() == null) return false;
        return current.getAlbum().getId() != null && current.getAlbum().getId().equals(other.getAlbum().getId())
                && current.getTracknum() != null && other.getTracknum() != null
                && current.getTracknum() + offset == other.getTracknum();
    }

    private static Double value(Float f) {
        return f != null ? Double.valueOf(f) : null;
    }

    /** Perl: preventClipping($gain, $peak) — the gain reduced so the peak does not clip */
    public static Double preventClipping(Double gain, Double peak) {
        if (peak != null && gain != null && peak > 0) {
            double noclip = -20 * (Math.log(peak) / Math.log(10));
            if (noclip < gain) {
                return noclip;
            }
        }

        return gain;
    }
}
