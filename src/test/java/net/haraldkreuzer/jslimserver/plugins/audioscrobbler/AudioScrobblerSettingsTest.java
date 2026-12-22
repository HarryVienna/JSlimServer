package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.PlayerScrobblerSettings.QueuedTrack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The settings of the scrobbler: what is ignored (Perl: checkScrobble) and a queue stored before "loved" existed */
class AudioScrobblerSettingsTest {

    @TempDir
    Path prefs;

    private static AudioScrobblerSettings ignoring(List<String> genres, List<String> artists, List<String> albums,
                                                   List<String> titles) {
        return AudioScrobblerSettings.DEFAULTS.withIgnoreGenres(genres).withIgnoreArtists(artists)
                .withIgnoreAlbums(albums).withIgnoreTitles(titles);
    }

    @Test
    void aWordOfTheListsMatchesPartOfTheValueIgnoringCase() {
        AudioScrobblerSettings settings = ignoring(List.of("audiobook"), List.of("various"), List.of("live"), List.of("intro"));

        assertThat(settings.isIgnored("Various Artists", "A", "B", List.of())).isTrue();
        assertThat(settings.isIgnored("X", "Live at Wembley", "B", List.of())).isTrue();
        assertThat(settings.isIgnored("X", "A", "Intro (Reprise)", List.of())).isTrue();
        assertThat(settings.isIgnored("X", "A", "B", List.of("Pop", "Audiobooks"))).isTrue();
        assertThat(settings.isIgnored("X", "A", "B", List.of("Pop"))).isFalse();
        assertThat(settings.isIgnored(null, null, null, List.of())).isFalse();
    }

    @Test
    void emptyWordsIgnoreNothing() {
        assertThat(ignoring(List.of(" "), List.of(""), List.of(), List.of()).isIgnored("A", "B", "C", List.of("D"))).isFalse();
    }

    @Test
    void aQueueStoredBeforeLovedExistedIsKept() throws IOException {
        PlayerId id = PlayerId.of("00:04:20:2b:05:91");
        QueuedTrack track = new QueuedTrack("Artist", "Title", Optional.of("Album"), 1, 200, 1_700_000_000L, "P", false);
        SettingsStore store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), e -> { });
        store.open(PlayerScrobblerSettings.AREA, id, DeviceProfile.CLIENT);
        store.update(PlayerScrobblerSettings.AREA, id, s -> s.withQueue(List.of(track)));
        store.close();

        // the file as it was before: without the key loved
        Path file;
        try (Stream<Path> files = Files.walk(prefs)) {
            file = files.filter(p -> p.toString().endsWith("audioscrobbler.yaml")).findFirst().orElseThrow();
        }
        String yaml = Files.readString(file);
        assertThat(yaml).contains("loved: false");
        Files.writeString(file, yaml.replaceAll("(?m)^\\s*loved: false\\R", ""));

        SettingsStore again = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), e -> { });
        PlayerScrobblerSettings loaded = again.open(PlayerScrobblerSettings.AREA, id, DeviceProfile.CLIENT);

        assertThat(loaded.queue()).containsExactly(track);
        assertThat(loaded.account()).isEqualTo(Optional.empty());
    }

    @Test
    void theQueueFileHoldsTheTrackAndNothingDerivedFromIt() throws IOException {
        PlayerId id = PlayerId.of("00:04:20:2b:05:91");
        QueuedTrack track = new QueuedTrack("Artist", "Title", Optional.of("Album"), 1, 200, 1_700_000_000L, "P", false);
        // a stream has no album: none, written as null as before
        QueuedTrack stream = new QueuedTrack("Station", "Song", Optional.empty(), 0, 180, 1_700_000_300L, "R", false);
        assertThat(track.isEligible()).isTrue();
        SettingsStore store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), e -> { });
        store.open(PlayerScrobblerSettings.AREA, id, DeviceProfile.CLIENT);
        store.update(PlayerScrobblerSettings.AREA, id, s -> s.withQueue(List.of(track, stream)));
        store.close();

        Path file;
        try (Stream<Path> files = Files.walk(prefs)) {
            file = files.filter(p -> p.toString().endsWith("audioscrobbler.yaml")).findFirst().orElseThrow();
        }
        assertThat(Files.readString(file)).contains("title: Title", "album: Album", "album: null")
                .doesNotContain("eligible");

        SettingsStore again = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), e -> { });
        assertThat(again.open(PlayerScrobblerSettings.AREA, id, DeviceProfile.CLIENT).queue())
                .containsExactly(track, stream);
    }
}
