package net.haraldkreuzer.jslimserver.core.player;

/**
 * What a player is doing, read in its mailbox (Perl: the values statusQuery takes from the client, its prefs and
 * Slim::Player::Source). The LMS form of it is made by control.
 *
 * @param name            the player name, null if it has none
 * @param ip              address:port of the SlimProto connection, null if not connected
 * @param isPlayer        Perl: $client->isPlayer — false for a client that is no player (none ported yet)
 * @param signalStrength  0..100 for a SlimProto player, null for others
 * @param waitingToPlay   Perl: isPlaying() but not isPlaying('really') — buffering
 * @param song            the playing song, also after stop (Perl: playingSong keeps the last one), null if none
 * @param sleep           a running sleep timer, null if none
 * @param sequenceNumber  Perl: $client->sequenceNumber — the seq_no SqueezePlay sent last, null if none
 * @param savedPlaylist   the saved playlist the play queue was loaded from (Perl: currentPlaylist), null if none
 * @param currentIndex    Perl: playingSongIndex — position of the playing entry in playing order
 * @param playlistTimestamp Perl: currentPlaylistUpdateTime, epoch seconds
 * @param digitalVolumeControl the player pref digitalVolumeControl, null if not set
 * @param idle            no key pressed for the screensaver timeout (Perl: lastIRTime older than screensavertimeout)
 */
public record PlayerStatus(String name, boolean connected, String ip, boolean isPlayer, boolean power,
                           Integer signalStrength, Mode mode, boolean waitingToPlay, Song song, Sleep sleep,
                           Mixer mixer, int repeat, int shuffle, Integer sequenceNumber, SavedPlaylist savedPlaylist,
                           int playlistTracks, int currentIndex, double playlistTimestamp,
                           Integer digitalVolumeControl, boolean needsUpgrade, boolean upgrading, boolean idle) {

    /** Perl: Slim::Player::Source::playmode — play also while buffering */
    public enum Mode { PLAY, PAUSE, STOP }

    /**
     * @param currentTitle the title of a remote stream (ICY, Perl: getCurrentTitle), null for a library track
     * @param time         seconds played (Perl: songTime)
     * @param duration     seconds, 0 if unknown (radio)
     */
    public record Song(boolean remote, String currentTitle, double time, double duration, boolean canSeek) {}

    /**
     * @param minutes      the sleep time that was set (Perl: currentSleepTime — "for some reason this is minutes")
     * @param secondsLeft  until the player powers off, at least 0
     */
    public record Sleep(double minutes, double secondsLeft) {}

    /**
     * The mixer settings (Perl: the client prefs volume, mute, bass, treble, pitch — null if not set) and what the
     * device can adjust.
     *
     * @param volume 0..100, negative while muted
     */
    public record Mixer(Integer volume, Boolean muted, Integer bass, Integer treble, Integer pitch,
                        boolean volumeControl, boolean adjustsBass, boolean adjustsTreble, boolean adjustsPitch) {}

    /** Perl: $client->currentPlaylist and currentPlaylistModified */
    public record SavedPlaylist(long id, String title, boolean modified) {}
}
