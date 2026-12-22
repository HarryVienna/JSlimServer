package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerAccountChoice.ChooseAccount;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerSettings.Account;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The account of a player chosen on the device (Perl: AudioScrobbler::Plugin jiveSettingsMenu, jiveSettingsCommand) */
class AudioScrobblerAccountChoiceTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");

    @TempDir
    Path prefs;

    private SettingsStore store;
    private final AtomicReference<PlayerScrobblerSettings> playerState =
            new AtomicReference<>(new PlayerScrobblerSettings(Optional.of("harald"), List.of()));
    private final Player player = mock(Player.class);
    private AudioScrobblerAccountChoice choice;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), event -> { });
        accounts("harald", "anna");
        PlayerSettingsService playerSettings = mock(PlayerSettingsService.class);
        when(playerSettings.get(PlayerScrobblerSettings.AREA, ID)).thenAnswer(i -> playerState.get());
        when(playerSettings.update(eq(PlayerScrobblerSettings.AREA), eq(ID), any()))
                .thenAnswer(i -> playerState.updateAndGet((UnaryOperator<PlayerScrobblerSettings>) i.getArgument(2)));
        when(player.id()).thenReturn(ID);
        choice = new AudioScrobblerAccountChoice(store, playerSettings);
    }

    private void accounts(String... names) {
        List<Account> accounts = java.util.Arrays.stream(names)
                .map(name -> new Account(name, Account.hashCleartextPassword("pw"), Optional.empty())).toList();
        store.update(AudioScrobblerSettings.AREA, s -> s.withAccounts(accounts));
    }

    private List<HomeEntry.Option> options() {
        return choice.options(new MenuContext(player, true));
    }

    private static HomeEntry.Option option(MenuText title, boolean chosen, String user) {
        return new HomeEntry.Option(title, chosen, AudioScrobblerPlugin.ID, "account", new ChooseAccount(user));
    }

    @Test
    void theAccountsByName_thenDoNotScrobble_thePlayersOneChosen() {
        assertThat(options()).containsExactly(option(MenuText.text("harald"), true, "harald"),
                option(MenuText.text("anna"), false, "anna"),
                option(MenuText.token("PLUGIN_AUDIOSCROBBLER_SCROBBLING_DISABLED"), false, "0"));
    }

    /** Perl: radio => ($selected eq $account->{username} && $enabled) */
    @Test
    void whileScrobblingIsOff_noAccountIsChosen() {
        store.update(AudioScrobblerSettings.AREA, s -> s.withEnableScrobbling(false));
        assertThat(options()).noneMatch(HomeEntry.Option::chosen);
    }

    @Test
    void withoutAnAccount_noOptions() {
        accounts();
        assertThat(options()).isEmpty();
    }

    @Test
    void choosingAnAccount_orNone_orAnUnknownOne() {
        choice.choose(ID, new ChooseAccount("anna"));
        assertThat(playerState.get().account()).contains("anna");

        choice.choose(ID, new ChooseAccount("0"));
        assertThat(playerState.get().account()).isEmpty();

        choice.choose(ID, new ChooseAccount("nobody"));
        assertThat(playerState.get().account()).isEmpty();
        assertThat(options().getLast().chosen()).isTrue();
    }
}
