package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import jakarta.validation.constraints.NotBlank;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.plugin.ActionResult;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The account a player scrobbles to, chosen on the device (Perl: AudioScrobbler::Plugin setMode, jiveSettingsMenu,
 * jiveSettingsCommand): the accounts by their names and "Do not scrobble" last. Unlike Perl, the display has the same
 * list as the controllers (Perl: "Do not scrobble" first and "Use account …" there), and both offer nothing without
 * an account (Perl: the controllers always offer "Do not scrobble").
 */
@Component
@ConditionalOnPlugin(value = AudioScrobblerPlugin.ID, enabledByDefault = AudioScrobblerPlugin.ENABLED_BY_DEFAULT)
public class AudioScrobblerAccountChoice {

    /** the account of the command that scrobbles to none (Perl: account 0) */
    static final String NONE = "0";

    /** @param user the name of the account, 0: none (Perl: audioscrobbler account user:…) */
    public record ChooseAccount(@NotBlank String user) {
    }

    private final SettingsStore serverSettings;
    private final PlayerSettingsService playerSettings;

    public AudioScrobblerAccountChoice(SettingsStore serverSettings, PlayerSettingsService playerSettings) {
        this.serverSettings = serverSettings;
        this.playerSettings = playerSettings;
    }

    /**
     * Perl: jiveSettingsMenu — an account is chosen while scrobbling is on and it is the player's, "Do not scrobble"
     * while the player has none
     */
    public List<HomeEntry.Option> options(MenuContext context) {
        AudioScrobblerSettings global = serverSettings.get(AudioScrobblerSettings.AREA);
        if (context.player() == null || global.accounts().isEmpty()) return List.of();
        Optional<String> current = playerSettings.get(PlayerScrobblerSettings.AREA, context.player().id()).account();
        List<HomeEntry.Option> options = new ArrayList<>();
        for (AudioScrobblerSettings.Account account : global.accounts()) {
            options.add(option(MenuText.text(account.username()),
                    global.enableScrobbling() && current.equals(Optional.of(account.username())), account.username()));
        }
        options.add(option(MenuText.token("PLUGIN_AUDIOSCROBBLER_SCROBBLING_DISABLED"), current.isEmpty(), NONE));
        return options;
    }

    private static HomeEntry.Option option(MenuText title, boolean chosen, String user) {
        return new HomeEntry.Option(title, chosen, AudioScrobblerPlugin.ID, AudioScrobblerPlugin.CHOOSE_ACCOUNT,
                new ChooseAccount(user));
    }

    /**
     * Perl: jiveSettingsCommand → changeAccount — the player scrobbles to the account, to none with 0; what else the
     * change does follows the setting ({@link AudioScrobbler}). An account that is not stored changes nothing.
     */
    public ActionResult choose(PlayerId player, ChooseAccount params) {
        String user = params.user();
        if (!NONE.equals(user) && serverSettings.get(AudioScrobblerSettings.AREA).findAccount(user).isEmpty()) {
            return new ActionResult.Done(null);
        }
        Optional<String> account = NONE.equals(user) ? Optional.empty() : Optional.of(user);
        playerSettings.update(PlayerScrobblerSettings.AREA, player, s -> s.withAccount(account));
        return new ActionResult.Done(null);
    }
}
