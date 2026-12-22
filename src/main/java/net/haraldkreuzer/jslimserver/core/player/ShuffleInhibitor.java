package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

/**
 * A part of the core that switches a player's shuffle off while it runs (Perl: Slim::Player::Playlist::shuffle — "If
 * Random Play mode is active, return 0", and $client->shuffleInhibit for plugins). The stored shuffle mode stays; the
 * playback plays and shows it as off. Spring beans, asked by {@link Playback#shuffle()}.
 */
public interface ShuffleInhibitor {

    /** Shuffle is off for the player now */
    boolean inhibitsShuffle(PlayerId player);
}
