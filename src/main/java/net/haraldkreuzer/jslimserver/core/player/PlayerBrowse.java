package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * The browse settings that apply to a player: its own value, else the library's (Perl: $prefs->client($client)->get,
 * which falls back to the server pref). Without a player, the library's.
 */
@Component
public class PlayerBrowse {

    private final SettingsStore settings;
    private final PlayerSettingsService playerSettings;
    private final PlayerQueries queries;

    public PlayerBrowse(SettingsStore settings, PlayerSettingsService playerSettings, PlayerQueries queries) {
        this.settings = settings;
        this.playerSettings = playerSettings;
        this.queries = queries;
    }

    /** whether playing a track of a list plays the whole list (Perl: playtrackalbum) */
    public boolean playWholeAlbum(Optional<PlayerId> player) {
        return player.flatMap(id -> own(id).playWholeAlbum()).orElseGet(() -> library().playWholeAlbum());
    }

    /**
     * Whether a touch on a track asks what to do instead of replacing the queue (Perl: XMLBrowser
     * _defeatDestructiveTouchToPlay): the mode asked for, else the player's, else the library's; it decides on the queue
     * as it is now. Without a player every mode but REPLACE protects.
     */
    public boolean protectsQueueOnTouch(Optional<PlayerId> player, Optional<TouchToPlay> asked) {
        TouchToPlay mode = asked.or(() -> player.flatMap(id -> own(id).touchToPlay()))
                .orElseGet(() -> library().touchToPlay());
        return player.map(id -> queries.queue(id).orElse(QueueView.EMPTY).protectsOnTouch(mode))
                .orElse(mode != TouchToPlay.REPLACE);
    }

    private PlayerSettings.Browse own(PlayerId player) {
        return playerSettings.get(PlayerSettings.AREA, player).browse();
    }

    private LibrarySettings.Browse library() {
        return settings.get(LibrarySettings.AREA).browse();
    }
}
