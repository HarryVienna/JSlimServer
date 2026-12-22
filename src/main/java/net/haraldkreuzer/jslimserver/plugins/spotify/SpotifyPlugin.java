package net.haraldkreuzer.jslimserver.plugins.spotify;

import jakarta.validation.constraints.NotBlank;
import net.haraldkreuzer.jslimserver.core.plugin.ActionResult;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.plugin.PluginAction;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.Secret;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Spotify Connect plugin (Spotify Soloist + PipeWire null-sink, zero C code).
 * Always loaded so the plugin can be toggled in settings; its runtime beans carry {@code @ConditionalOnPlugin(ID)}.
 */
@Configuration
public class SpotifyPlugin {

    public static final String ID = "spotify";
    public static final boolean ENABLED_BY_DEFAULT = false;
    public static final String VERSION = "1.0";
    public static final String SET_API_KEY = "setApiKey";
    public static final String CLEAR_API_KEY = "clearApiKey";

    /** Empty parameter record for parameterless server-wide plugin actions. */
    public record NoParams() {
    }

    /** Masked parameter record for storing the Spotify Soloist API key without exposing it over JSON-RPC. */
    public record SetApiKey(@Label("PLUGIN_SPOTIFY_API_KEY") @Secret @NotBlank String apiKey) {
    }

    @Bean
    public PluginDescriptor spotifyDescriptor() {
        return new PluginDescriptor(
                ID,
                "PLUGIN_SPOTIFY_MODULE_NAME",
                "PLUGIN_SPOTIFY_DESC",
                VERSION,
                Optional.empty(),
                List.of(SpotifySettings.AREA, PlayerSpotifySettings.AREA),
                ENABLED_BY_DEFAULT);
    }

    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public PluginAction<SetApiKey> spotifySetApiKeyAction(SettingsStore settingsStore) {
        return new PluginAction<>(
                ID,
                SET_API_KEY,
                "PLUGIN_SPOTIFY_ACTION_SET_API_KEY",
                SetApiKey.class,
                PluginAction.Scope.SERVER,
                (player, params) -> {
                    String trimmed = params.apiKey().trim();
                    settingsStore.update(SpotifySettings.AREA, current -> current.withApiKey(trimmed));
                    return CompletableFuture.completedFuture(new ActionResult.Done("PLUGIN_SPOTIFY_API_KEY_SAVED"));
                });
    }

    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public PluginAction<NoParams> spotifyClearApiKeyAction(SettingsStore settingsStore) {
        return new PluginAction<>(
                ID,
                CLEAR_API_KEY,
                "PLUGIN_SPOTIFY_ACTION_CLEAR_API_KEY",
                NoParams.class,
                PluginAction.Scope.SERVER,
                (player, params) -> {
                    settingsStore.update(SpotifySettings.AREA, current -> current.withApiKey(""));
                    return CompletableFuture.completedFuture(new ActionResult.Done("PLUGIN_SPOTIFY_API_KEY_CLEARED"));
                });
    }

    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public PluginAction<NoParams> spotifyRestartAction(SoloistManager manager) {
        return new PluginAction<>(
                ID,
                "restart",
                "PLUGIN_SPOTIFY_ACTION_RESTART",
                NoParams.class,
                PluginAction.Scope.SERVER,
                (player, params) -> {
                    manager.restartAll();
                    return CompletableFuture.completedFuture(new ActionResult.Done("PLUGIN_SPOTIFY_RESTARTED"));
                });
    }

    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public PluginAction<NoParams> spotifyStatusAction(SoloistManager manager) {
        return new PluginAction<>(
                ID,
                "status",
                "PLUGIN_SPOTIFY_ACTION_STATUS",
                NoParams.class,
                PluginAction.Scope.SERVER,
                (player, params) -> CompletableFuture.completedFuture(manager.statusResult()));
    }

    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public PluginAction<NoParams> spotifyUpdateAction(SoloistManager manager) {
        return new PluginAction<>(
                ID,
                "updateSoloist",
                "PLUGIN_SPOTIFY_ACTION_UPDATE",
                NoParams.class,
                PluginAction.Scope.SERVER,
                (player, params) -> manager.updateSoloistAsync());
    }
}
