package net.haraldkreuzer.jslimserver.control.settings;

import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.favorites.PlayerPresets;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The player prefs under their LMS names. */
class PlayerPrefsTest {

    private static final PlayerId RADIO = PlayerId.of("00:04:20:2b:05:91");

    private final PlayerSettingsService service = mock(PlayerSettingsService.class);
    private final ServerPrefs serverPrefs = mock(ServerPrefs.class);
    private final ProtocolHandlers protocols = mock(ProtocolHandlers.class);
    private final PlayerPrefs prefs = new PlayerPrefs(service, serverPrefs, new PlayerPresets(service, protocols));
    private final AtomicReference<PlayerSettings> settings =
            new AtomicReference<>(PlayerSettings.defaults(DeviceProfile.CLIENT));

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(service.get(PlayerSettings.AREA, RADIO)).thenAnswer(i -> settings.get());
        // the service: the change on the settings held, kept if it is valid
        when(service.tryUpdate(eq(PlayerSettings.AREA), eq(RADIO), any())).thenAnswer(i -> {
            SettingsValues.Outcome<PlayerSettings> outcome =
                    ((Function<PlayerSettings, SettingsValues.Outcome<PlayerSettings>>) i.getArgument(2)).apply(settings.get());
            if (outcome instanceof SettingsValues.Outcome.Valid<PlayerSettings>(PlayerSettings after)) settings.set(after);
            return outcome;
        });
        when(serverPrefs.read("playtrackalbum")).thenReturn(Optional.of("1"));
    }

    @Test
    void aPrefLeftToTheServerAnswersTheServers() {
        assertThat(prefs.read(RADIO, "playtrackalbum")).contains("1");

        prefs.write(RADIO, "playtrackalbum", "0");

        assertThat(prefs.read(RADIO, "playtrackalbum")).contains("0");
    }

    @Test
    void theHiddenNodesOfMyMusic() {
        assertThat(prefs.read(RADIO, "disabled_myMusicGenres")).isEmpty();

        prefs.write(RADIO, "disabled_myMusicGenres", "1");

        assertThat(settings.get().browse().hiddenMenuNodes()).containsExactly("myMusicGenres");
        assertThat(prefs.read(RADIO, "disabled_myMusicGenres")).contains("1");
    }

    @Test
    void syncIsAlwaysOffForSqueezer() {
        assertThat(prefs.read(RADIO, "syncVolume")).contains("0");
        prefs.write(RADIO, "syncPower", "1");
        assertThat(prefs.read(RADIO, "syncPower")).contains("0");
    }

    @Test
    void aValueTheSettingDoesNotTakeChangesNothing() {
        PlayerSettings before = settings.get();

        prefs.write(RADIO, "transitionType", "9");
        prefs.write(RADIO, "bufferThreshold", "lots");

        assertThat(settings.get()).isEqualTo(before);
    }

    @Test
    void aChangeNamesItsLmsPrefs() {
        PlayerSettings before = settings.get();
        PlayerSettings after = PlayerPrefTable.withHidden(
                before.withAudio(before.audio().withReplayGain(PlayerSettings.ReplayGain.ALBUM)), "myMusicYears", true);

        Set<String> changed = prefs.changed(
                new SettingsChanged.PerPlayer<>(RADIO,PlayerSettings.AREA, before, after));

        assertThat(changed).containsExactlyInAnyOrder("replayGainMode", "disabled_myMusicYears");
    }

    @Test
    void writingPresetsViaPlayerPrefResolvesProtocolBookmark() {
        when(protocols.bookmark("spotifyconnect://00:04:20:2b:05:91")).thenReturn(Optional.of(
                new ProtocolHandler.Bookmark("spotify:playlist:abc", "SOHN Radio", "https://i.scdn.co/cover")));

        prefs.write(RADIO, "presets", List.of(
                Map.of("URL", "spotifyconnect://00:04:20:2b:05:91", "text", "Nil", "type", "audio")));

        PlayerSettings.Preset saved = settings.get().preset(1).orElseThrow();
        assertThat(saved.url()).isEqualTo("spotify:playlist:abc");
        assertThat(saved.title()).isEqualTo("SOHN Radio");
        assertThat(saved.image()).contains("https://i.scdn.co/cover");
    }
}
