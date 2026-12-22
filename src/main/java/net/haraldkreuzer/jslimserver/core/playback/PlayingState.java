package net.haraldkreuzer.jslimserver.core.playback;


/**
 * Playback at the player. Perl: STOPPED, BUFFERING, WAITING_TO_SYNC, PLAYING, PAUSED — without WAITING_TO_SYNC,
 * which only exists for a sync group.
 */
public enum PlayingState { STOPPED, BUFFERING, PLAYING, PAUSED }
