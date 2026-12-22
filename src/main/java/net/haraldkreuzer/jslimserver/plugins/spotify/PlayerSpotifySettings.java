package net.haraldkreuzer.jslimserver.plugins.spotify;

import lombok.With;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.util.Optional;

/**
 * Per-player Spotify Connect settings, stored in {@code prefs/players/<player>/plugins/spotify.yaml}.
 */
@With
public record PlayerSpotifySettings(
        @Label("PLUGIN_SPOTIFY_PLAYER_ENABLED") @Help("PLUGIN_SPOTIFY_PLAYER_ENABLED_DESC")
        boolean enabled,
        @Label("PLUGIN_SPOTIFY_PLAYER_DEVICE_NAME") @Help("PLUGIN_SPOTIFY_PLAYER_DEVICE_NAME_DESC")
        Optional<String> deviceNameOverride
) {

    public static final PlayerSpotifySettings DEFAULTS = new PlayerSpotifySettings(true, Optional.empty());

    public static final SettingsArea.PerPlayer<PlayerSpotifySettings> AREA =
            new SettingsArea.PerPlayer<>("plugins/spotify", PlayerSpotifySettings.class, device -> DEFAULTS);
}
