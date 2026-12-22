package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import net.haraldkreuzer.jslimserver.core.plugin.ActionResult;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.plugin.PluginAction;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * The AudioScrobbler as a plugin (Perl: Slim::Plugin::AudioScrobbler install.xml — no icon of its own). Always
 * loaded, also when the plugin is off, so that it can be switched on again; its working beans carry
 * {@code @ConditionalOnPlugin(ID)}.
 */
@Configuration
public class AudioScrobblerPlugin {

    public static final String ID = "audioscrobbler";

    /** Perl: install.xml defaultState enabled — also the default of {@code @ConditionalOnPlugin} on its beans */
    public static final boolean ENABLED_BY_DEFAULT = true;

    /** Perl: install.xml version */
    public static final String VERSION = "1.0";

    /** the action that chooses the account of a player (Perl: audioscrobbler account) */
    public static final String CHOOSE_ACCOUNT = "account";

    /** @param url the song to love; empty: the one that plays (Perl: _url) */
    public record LoveTrack(Optional<String> url) {
    }

    @Bean
    public PluginDescriptor audioScrobblerDescriptor() {
        return new PluginDescriptor(ID, "PLUGIN_AUDIOSCROBBLER_MODULE_NAME", "SETUP_PLUGIN_AUDIOSCROBBLER_OVERVIEW",
                VERSION, Optional.empty(), List.of(AudioScrobblerSettings.AREA, PlayerScrobblerSettings.AREA),
                ENABLED_BY_DEFAULT);
    }

    /** Perl: addDispatch(['audioscrobbler', 'loveTrack', '_url']) — in the player's mailbox */
    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public PluginAction<LoveTrack> audioScrobblerLoveTrack(AudioScrobbler scrobbler) {
        return new PluginAction<>(ID, "loveTrack", "PLUGIN_AUDIOSCROBBLER_LOVE_TRACK", LoveTrack.class,
                PluginAction.Scope.PLAYER,
                (player, params) -> CompletableFuture.completedFuture(
                        player.isPresent() && scrobbler.love(player.get(), params.url().orElse(""))
                                ? new ActionResult.Done("PLUGIN_AUDIOSCROBBLER_TRACK_LOVED")
                                : new ActionResult.Done(null)),
                List.of("url"));
    }

    /** Perl: addDispatch(['audioscrobbler', 'account'], [1, 0, 1, \&jiveSettingsCommand]) — in the player's mailbox */
    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public PluginAction<AudioScrobblerAccountChoice.ChooseAccount> audioScrobblerChooseAccount(
            AudioScrobblerAccountChoice choice) {
        return new PluginAction<>(ID, CHOOSE_ACCOUNT, "SETUP_PLUGIN_AUDIOSCROBBLER_PLAYER",
                AudioScrobblerAccountChoice.ChooseAccount.class, PluginAction.Scope.PLAYER,
                (player, params) -> CompletableFuture.completedFuture(player.isPresent()
                        ? choice.choose(player.get(), params) : new ActionResult.Done(null)));
    }

    /**
     * Perl: jiveSettings (node advancedSettings, weight 100) and playerMenu SETTINGS with setMode — the account of the
     * player on the device
     */
    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public MenuFeed audioScrobblerSettingsFeed(AudioScrobblerAccountChoice choice) {
        return MenuFeed.playerSetting(ID, "audioscrobbler", "PLUGIN_AUDIOSCROBBLER_MODULE_NAME", 100, choice::options);
    }
}
