package net.haraldkreuzer.jslimserver.core.alarm;

import java.util.List;

/**
 * Sounds an alarm can play that come from elsewhere: the favorites, Random Mix and the server's own sounds (Perl:
 * Slim::Utils::Alarm getPlaylists — the favorites, the sounds plugin, addPlaylists of other plugins). A bean of this
 * type is asked each time the sounds are listed.
 */
public interface AlarmSoundSource {

    /**
     * Where its kinds come: before the saved playlists (negative, Perl: the favorites) or after them (positive, Perl:
     * the sounds, the playlists of other plugins); the current playlist is always first
     */
    int position();

    /** Its kinds of sounds now; an empty kind is not shown */
    List<AlarmSounds.Kind> kinds();
}
