package net.haraldkreuzer.jslimserver.core.playback;

/**
 * Start streaming a song to the player (Perl: the params of $player->play in _Stream).
 *
 * @param song        the song
 * @param streamUrl   where the player gets the data (from {@link SongSource#open})
 * @param seek        where to start, null for the beginning
 * @param fromStopped the player was stopped (Perl: then the volume is set before streaming)
 * @param reconnect   the stream goes on after the player lost its connection (Perl: _Stream reconnect — strm flag 0x40)
 */
public record StreamRequest<S extends PlayableSong>(S song, String streamUrl, SeekData seek, boolean fromStopped,
                                                    boolean reconnect) {

    public StreamRequest(S song, String streamUrl, SeekData seek, boolean fromStopped) {
        this(song, streamUrl, seek, fromStopped, false);
    }
}
