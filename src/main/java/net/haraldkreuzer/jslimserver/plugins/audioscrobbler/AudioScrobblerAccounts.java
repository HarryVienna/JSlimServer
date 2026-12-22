package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import jakarta.validation.constraints.NotBlank;
import net.haraldkreuzer.jslimserver.core.plugin.ActionResult;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.plugin.PluginAction;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.Secret;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerSettings.Account;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * The accounts of the scrobbler (Perl: Slim::Plugin::AudioScrobbler::Settings handler): an account is added with its
 * name and password, checked at once with a handshake and only then stored — the password as its MD5 hash, which the
 * protocol 1.2.1 needs; an account is removed by its name. Players that used a removed account no longer
 * scrobble ({@link AudioScrobblerSettings#findAccount} finds nothing).
 */
@Configuration
@ConditionalOnPlugin(value = AudioScrobblerPlugin.ID, enabledByDefault = AudioScrobblerPlugin.ENABLED_BY_DEFAULT)
public class AudioScrobblerAccounts {

    public static final String ADD = "addAccount";
    public static final String REMOVE = "removeAccount";

    /**
     * @param apiUrl a handshake URL of another service with the same protocol (e.g. Libre.fm), empty: Last.fm
     */
    public record AddAccount(@Label("SETUP_USERNAME") @NotBlank String username,
                             @Label("SETUP_PASSWORD") @Secret @NotBlank String password,
                             @Label("PLUGIN_AUDIOSCROBBLER_API_URL") Optional<String> apiUrl) {
    }

    public record RemoveAccount(@Label("SETUP_USERNAME") @NotBlank String username) {
    }

    private final SettingsStore settings;
    private final AudioScrobblerClient client;

    public AudioScrobblerAccounts(SettingsStore settings, AudioScrobblerClient client) {
        this.settings = settings;
        this.client = client;
    }

    @Bean
    public PluginAction<AddAccount> audioScrobblerAddAccount() {
        return new PluginAction<>(AudioScrobblerPlugin.ID, ADD, "SETUP_PLUGIN_AUDIOSCROBBLER_ACCOUNTS_USERNAME_PASSWORD",
                AddAccount.class, PluginAction.Scope.SERVER, (player, params) -> add(params));
    }

    @Bean
    public PluginAction<RemoveAccount> audioScrobblerRemoveAccount() {
        return new PluginAction<>(AudioScrobblerPlugin.ID, REMOVE, "SETUP_PLUGIN_AUDIOSCROBBLER_ACCOUNTS_DELETE",
                RemoveAccount.class, PluginAction.Scope.SERVER, (player, params) -> remove(params));
    }

    /** Checks the account with a handshake; stores it (replacing one of the same name) only when Last.fm accepts it */
    CompletableFuture<ActionResult> add(AddAccount params) {
        Account account = new Account(params.username().trim(), Account.hashCleartextPassword(params.password()),
                params.apiUrl().filter(url -> !url.isBlank()));
        return client.verify(account).thenApply(verification -> switch (verification.status()) {
            case OK -> {
                settings.update(AudioScrobblerSettings.AREA, current -> current.withAccounts(replaced(current, account)));
                yield new ActionResult.Done("PLUGIN_AUDIOSCROBBLER_VALID_LOGIN");
            }
            case BADAUTH -> new ActionResult.Failed("PLUGIN_AUDIOSCROBBLER_BADAUTH", List.of(),
                    Map.of("password", "PLUGIN_AUDIOSCROBBLER_BADAUTH"));
            case BANNED -> new ActionResult.Failed("PLUGIN_AUDIOSCROBBLER_BANNED");
            case BADTIME -> new ActionResult.Failed("PLUGIN_AUDIOSCROBBLER_BADTIME");
            case FAILED -> new ActionResult.Failed("SETUP_PLUGIN_AUDIOSCROBBLER_LOGIN_ERROR",
                    List.of(verification.detail()), Map.of());
        });
    }

    /** Removes the account of that name; nothing to do if there is none */
    CompletableFuture<ActionResult> remove(RemoveAccount params) {
        String name = params.username().trim();
        settings.update(AudioScrobblerSettings.AREA, current -> current.withAccounts(
                current.accounts().stream().filter(account -> !account.username().equals(name)).toList()));
        return CompletableFuture.completedFuture(new ActionResult.Done(null));
    }

    private static List<Account> replaced(AudioScrobblerSettings current, Account account) {
        List<Account> accounts = new ArrayList<>(current.accounts().stream()
                .filter(existing -> !existing.username().equals(account.username())).toList());
        accounts.add(account);
        return accounts;
    }
}
