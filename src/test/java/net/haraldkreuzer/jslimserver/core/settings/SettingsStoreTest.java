package net.haraldkreuzer.jslimserver.core.settings;

import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.event.EventListener;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SettingsStoreTest {

    // =================================================================================================================
    // Test records, in the form of the real ones
    // =================================================================================================================

    enum Transition { NONE, CROSSFADE, FADE_IN }

    record Audio(@Min(0) @Max(100) int volume, Transition transition, Duration fade) {
        Audio withVolume(int volume) {
            return new Audio(volume, transition, fade);
        }
    }

    record Library(List<Path> mediaDirs, boolean groupDiscs, Set<String> roles) {
        Library {
            mediaDirs = List.copyOf(mediaDirs);
            roles = Set.copyOf(roles);
        }
    }

    /** A rule over two values, as a method of the record */
    record Range(int from, int to) {
        @AssertTrue(message = "from must not be after to")
        boolean isOrdered() {
            return from <= to;
        }
    }

    record TestSettings(@Valid Audio audio, @Valid Library library, @Valid Range range, @Min(1) int itemsPerPage,
                        @NotNull String name) {
        static final TestSettings DEFAULTS = new TestSettings(
                new Audio(50, Transition.NONE, Duration.ofSeconds(10)),
                new Library(List.of(Path.of("music")), true, Set.of("ARTIST")),
                new Range(1, 5), 50, "server");

        TestSettings withAudio(Audio audio) {
            return new TestSettings(audio, library, range, itemsPerPage, name);
        }

        TestSettings withItemsPerPage(int itemsPerPage) {
            return new TestSettings(audio, library, range, itemsPerPage, name);
        }
    }

    record Tone(@Min(-23) @Max(100) int bass, @Min(0) @Max(100) int volume) {
        static Tone defaults(DeviceProfile device) {
            return new Tone("boom".equals(device.model()) ? 0 : 50, 50);
        }
    }

    static final SettingsArea.Global<TestSettings> AREA =
            new SettingsArea.Global<>("server", TestSettings.class, TestSettings.DEFAULTS);
    static final SettingsArea.Global<Tone> OTHER =
            new SettingsArea.Global<>("plugins/tone", Tone.class, new Tone(0, 0));
    static final SettingsArea.PerPlayer<Tone> PLAYER =
            new SettingsArea.PerPlayer<>("player", Tone.class, Tone::defaults);

    static final PlayerId RADIO = PlayerId.of("00:04:20:2b:05:91");
    static final DeviceProfile BOOM = new DeviceProfile("boom", "boom", "Squeezebox Boom",
            DeviceProfile.CLIENT.formats(),
            DeviceProfile.CLIENT.maxSampleRate(), DeviceProfile.CLIENT.maxSampleSize(), DeviceProfile.CLIENT.features(),
            DeviceProfile.CLIENT.mixer(), DeviceProfile.CLIENT.volumeCurve(), DeviceProfile.Display.BOOM, DeviceProfile.Home.BOOM);

    // =================================================================================================================

    @TempDir
    Path prefs;

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final List<Object> events = Collections.synchronizedList(new ArrayList<>());
    private final List<SettingsStore> stores = new ArrayList<>();

    private SettingsStore store() {
        SettingsStore store = new SettingsStore(prefs, validator, events::add);
        stores.add(store);
        return store;
    }

    @AfterEach
    void tearDown() {
        stores.forEach(SettingsStore::close);
    }

    private Path serverFile() {
        return prefs.resolve("server.yaml");
    }

    private void writeServerFile(String yaml) throws IOException {
        Files.writeString(serverFile(), yaml);
    }

    private static void awaitContent(Path file, String text) throws IOException, InterruptedException {
        for (int i = 0; i < 100 && !Files.readString(file).contains(text); i++) Thread.sleep(30);
        assertThat(Files.readString(file)).contains(text);
    }

    // =================================================================================================================
    // Loading over the defaults
    // =================================================================================================================

    @Test
    void withoutFileTheDefaultsAreWrittenAtOnce() throws IOException {
        assertThat(store().get(AREA)).isEqualTo(TestSettings.DEFAULTS);

        assertThat(Files.readString(serverFile())).contains("itemsPerPage: 50");
        assertThat(events).isEmpty();
    }

    @Test
    void theFileOverTheDefaults() throws IOException {
        writeServerFile("""
                audio:
                  volume: 30
                  fade: PT2.5S
                library:
                  mediaDirs:
                  - C:\\Music
                  - /mnt/music
                itemsPerPage: 100
                """);

        TestSettings settings = store().get(AREA);

        assertThat(settings.audio()).isEqualTo(new Audio(30, Transition.NONE, Duration.ofMillis(2500)));
        assertThat(settings.library().mediaDirs()).containsExactly(Path.of("C:\\Music"), Path.of("/mnt/music"));
        assertThat(settings.library().groupDiscs()).isTrue();
        assertThat(settings.itemsPerPage()).isEqualTo(100);
        assertThat(settings.range()).isEqualTo(TestSettings.DEFAULTS.range());
        assertThat(settings.name()).isEqualTo("server");
    }

    @Test
    void unknownKeysAreSkipped() throws IOException {
        writeServerFile("""
                removedLongAgo: 1
                audio:
                  volume: 30
                  stereoXl: 2
                itemsPerPage: 20
                """);

        TestSettings settings = store().get(AREA);

        assertThat(settings.audio().volume()).isEqualTo(30);
        assertThat(settings.itemsPerPage()).isEqualTo(20);
    }

    @Test
    void anInvalidValueFallsBackToItsDefault() throws IOException {
        writeServerFile("""
                audio:
                  volume: 150
                  transition: SLIDE
                  fade: soon
                library:
                  groupDiscs: false
                  mediaDirs: 7
                itemsPerPage: many
                name: null
                """);

        TestSettings settings = store().get(AREA);

        assertThat(settings.audio()).isEqualTo(TestSettings.DEFAULTS.audio());
        assertThat(settings.library().groupDiscs()).isFalse();      // the valid value next to them counts
        assertThat(settings.library().mediaDirs()).isEqualTo(TestSettings.DEFAULTS.library().mediaDirs());
        assertThat(settings.itemsPerPage()).isEqualTo(50);
        assertThat(settings.name()).isEqualTo("server");
    }

    @Test
    void wrongTypesFallBackToTheirDefaults() throws IOException {
        writeServerFile("""
                audio: 12
                itemsPerPage: 2.5
                range:
                  from: 3
                """);

        TestSettings settings = store().get(AREA);

        assertThat(settings.audio()).isEqualTo(TestSettings.DEFAULTS.audio());
        assertThat(settings.itemsPerPage()).isEqualTo(50);
        assertThat(settings.range()).isEqualTo(new Range(3, 5));
    }

    @Test
    void aBrokenRuleOverSeveralValuesResetsTheirRecord() throws IOException {
        writeServerFile("""
                range:
                  from: 9
                  to: 2
                itemsPerPage: 20
                """);

        TestSettings settings = store().get(AREA);

        assertThat(settings.range()).isEqualTo(TestSettings.DEFAULTS.range());
        assertThat(settings.itemsPerPage()).isEqualTo(20);
    }

    @Test
    void anUnreadableFileGivesTheDefaults() throws IOException {
        String broken = "audio: [volume: 30\n  : :";
        writeServerFile(broken);
        assertThat(store().get(AREA)).isEqualTo(TestSettings.DEFAULTS);
        assertThat(Files.readString(serverFile())).isEqualTo(broken);       // left for the user to repair

        writeServerFile("- just\n- a list\n");
        assertThat(store().get(new SettingsArea.Global<>("server", TestSettings.class, TestSettings.DEFAULTS)))
                .isEqualTo(TestSettings.DEFAULTS);
    }

    @Test
    void aFileMissingKeysIsWrittenBackAtOnce() throws IOException {
        // a section added since the file was written (the server's id: made at random, it must stay from now on)
        writeServerFile("""
                audio:
                  volume: 30
                itemsPerPage: 20
                """);

        TestSettings settings = store().get(AREA);

        assertThat(settings.audio().volume()).isEqualTo(30);
        assertThat(Files.readString(serverFile())).contains("volume: 30", "itemsPerPage: 20", "name: server",
                "transition: NONE", "groupDiscs: true");
        assertThat(store().get(AREA)).isEqualTo(settings);
    }

    // =================================================================================================================
    // Changing
    // =================================================================================================================

    @Test
    void aChangeIsReportedWithBeforeAndAfter() {
        SettingsStore store = store();

        TestSettings after = store.update(AREA, s -> s.withItemsPerPage(20));

        assertThat(after.itemsPerPage()).isEqualTo(20);
        assertThat(store.get(AREA)).isSameAs(after);
        assertThat(events).containsExactly(new SettingsChanged.Global<>(AREA, TestSettings.DEFAULTS, after));
    }

    /**
     * A change that may be refused (a client's values): computed on the settings as they are when the store takes it,
     * so a change of another field in the meantime stays; refused, nothing is stored and nothing reported
     */
    @Test
    void aChangeThatMayBeRefused_isLaidOverTheSettingsAsTheyAre_orChangesNothing() {
        SettingsStore store = store();
        store.update(AREA, s -> s.withItemsPerPage(20));
        events.clear();

        SettingsValues.Outcome<TestSettings> done = store.tryUpdate(AREA,
                s -> new SettingsValues.Outcome.Valid<>(s.withAudio(s.audio().withVolume(70))));

        TestSettings after = store.get(AREA);
        assertThat(done).isEqualTo(new SettingsValues.Outcome.Valid<>(after));
        assertThat(after.audio().volume()).isEqualTo(70);
        assertThat(after.itemsPerPage()).isEqualTo(20);
        assertThat(events).containsExactly(new SettingsChanged.Global<>(AREA, TestSettings.DEFAULTS.withItemsPerPage(20),
                after));
        events.clear();

        Map<String, SettingsValues.Problem> problems =
                Map.of("audio.volume", SettingsValues.Problem.of("SETTINGS_ERROR_VALUE", "x"));
        SettingsValues.Outcome<TestSettings> refused = store.tryUpdate(AREA,
                s -> new SettingsValues.Outcome.Invalid<>(problems));

        assertThat(refused.errors()).isEqualTo(problems);
        assertThat(store.get(AREA)).isSameAs(after);
        assertThat(events).isEmpty();
    }

    @Test
    void anEqualRecordChangesNothing() throws IOException, InterruptedException {
        SettingsStore store = store();
        store.get(AREA);
        String written = Files.readString(serverFile());

        TestSettings after = store.update(AREA, s -> s.withItemsPerPage(50));

        assertThat(after).isSameAs(TestSettings.DEFAULTS);
        assertThat(events).isEmpty();
        store.close();   // writes what waits: nothing
        assertThat(Files.readString(serverFile())).isEqualTo(written);
    }

    @Test
    void anInvalidChangeIsRefusedBeforeAnythingHappens() throws IOException, InterruptedException {
        SettingsStore store = store();
        store.get(AREA);
        String written = Files.readString(serverFile());

        SettingsValues.Outcome<TestSettings> refused = store.tryUpdate(AREA,
                s -> new SettingsValues.Outcome.Valid<>(s.withAudio(s.audio().withVolume(101))));
        assertThat(refused.errors()).containsOnlyKeys("audio.volume");
        assertThatThrownBy(() -> store.update(AREA, s -> s.withItemsPerPage(0)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("itemsPerPage");

        assertThat(store.get(AREA)).isEqualTo(TestSettings.DEFAULTS);
        assertThat(events).isEmpty();
        store.close();   // writes what waits: nothing
        assertThat(Files.readString(serverFile())).isEqualTo(written);
    }

    // =================================================================================================================
    // Writing
    // =================================================================================================================

    @Test
    void manyChangesAreWrittenOnceAfterTheQuietTime() throws IOException, InterruptedException {
        SettingsStore store = store();

        for (int volume = 1; volume <= 30; volume++) {
            int v = volume;
            store.update(AREA, s -> s.withAudio(s.audio().withVolume(v)));
        }

        assertThat(events).hasSize(30);
        assertThat(Files.readString(serverFile())).contains("volume: 50");     // still quiet time
        awaitContent(serverFile(), "volume: 30");
        assertThat(prefs.resolve("server.yaml.tmp")).doesNotExist();
    }

    @Test
    void closeWritesAtOnce() {
        SettingsStore store = store();
        store.update(AREA, s -> s.withItemsPerPage(20));

        store.close();

        assertThat(serverFile()).exists();
        assertThat(store().get(AREA).itemsPerPage()).isEqualTo(20);
    }

    @Test
    void theFileIsReadableYamlInTheOrderOfTheRecord() throws IOException {
        SettingsStore store = store();
        store.update(AREA, s -> new TestSettings(new Audio(30, Transition.FADE_IN, Duration.ofSeconds(10)),
                new Library(List.of(Path.of("music")), false, Set.of("ARTIST")), s.range(), 20, "my: server"));
        store.close();

        assertThat(Files.readString(serverFile()).replace("\r\n", "\n")).isEqualTo("""
                audio:
                  volume: 30
                  transition: FADE_IN
                  fade: PT10S
                library:
                  mediaDirs:
                  - music
                  groupDiscs: false
                  roles:
                  - ARTIST
                range:
                  from: 1
                  to: 5
                itemsPerPage: 20
                name: "my: server"
                """);
    }

    record Sets(Set<String> words, Set<Transition> transitions) {
        Sets {
            words = Set.copyOf(words);
            transitions = Set.copyOf(transitions);
        }
    }

    // records in the entries of lists, stored before keys were added
    record Play(int count, boolean loved) {
    }

    record Tag(String name, int weight) {
    }

    record Song(String title, int rating, @Valid Play play, List<@Valid Tag> tags, Optional<List<@Valid Tag>> extra) {
    }

    record Queue(List<@Valid Song> songs, Optional<List<@Valid Song>> later, String owner) {
    }

    static final SettingsArea.Global<Queue> QUEUE =
            new SettingsArea.Global<>("queue", Queue.class, new Queue(List.of(), Optional.empty(), "nobody"));

    private Path queueFile() {
        return prefs.resolve("queue.yaml");
    }

    @Test
    void newKeysAreAddedAtAnyDepthOfAListAndWrittenBackAtOnce() throws IOException {
        Files.writeString(queueFile(), """
                songs:
                - title: B
                  play:
                    count: 3
                  tags:
                  - name: x
                - title: A
                  rating: 4
                  play: {count: 1, loved: true}
                  tags: []
                  extra:
                  - name: y
                later:
                - title: C
                  rating: 1
                  tags: []
                  extra: null
                owner: me
                """);

        Queue loaded = store().get(QUEUE);

        // the values there stay, in their order; the new keys have their empty values: in a record within an
        // entry, in a list within an entry, in an optional list within an entry, a whole record in an optional list
        Queue expected = new Queue(List.of(
                new Song("B", 0, new Play(3, false), List.of(new Tag("x", 0)), Optional.empty()),
                new Song("A", 4, new Play(1, true), List.of(), Optional.of(List.of(new Tag("y", 0))))),
                Optional.of(List.of(new Song("C", 1, new Play(0, false), List.of(), Optional.empty()))), "me");
        assertThat(loaded).isEqualTo(expected);
        String written = Files.readString(queueFile());
        assertThat(written).contains("loved: false", "weight: 0", "rating: 0");
        assertThat(written.indexOf("title: B")).isLessThan(written.indexOf("title: A"));
        assertThat(store().get(QUEUE)).isEqualTo(expected);
    }

    @Test
    void aFileWithoutMissingKeysIsLeftAsItIs() throws IOException {
        String file = """
                # written by hand
                songs:
                - {title: B, rating: 2, play: {count: 3, loved: false}, tags: [], extra: null}
                later: null
                owner: me
                """;
        Files.writeString(queueFile(), file);

        assertThat(store().get(QUEUE).songs()).hasSize(1);
        assertThat(Files.readString(queueFile())).isEqualTo(file);
    }

    @Test
    void aKeyThatCannotBeAddedMakesTheListInvalidAndTheFileStays() throws IOException {
        String file = """
                songs:
                - rating: 2
                  play: {count: 3, loved: false}
                  tags: []
                later: null
                owner: me
                """;
        Files.writeString(queueFile(), file);

        Queue loaded = store().get(QUEUE);

        assertThat(loaded.songs()).isEmpty();                   // a song without a title: the list falls back, no null
        assertThat(loaded.owner()).isEqualTo("me");
        assertThat(Files.readString(queueFile())).isEqualTo(file);     // not written: the song stays in the file
    }

    @Test
    void aNullInAnEntryOfAListResetsTheListAsAtTheTop() throws IOException {
        Files.writeString(queueFile(), """
                songs:
                - title: null
                  rating: 2
                  play: {count: 3, loved: false}
                  tags: [{name: null, weight: 1}]
                  extra: null
                later:
                - {title: C, rating: 1, play: {count: 0, loved: false}, tags: [{name: null, weight: 1}], extra: null}
                owner: null
                """);

        Queue loaded = store().get(QUEUE);

        // null only means "none" for an Optional (extra), at any depth; anything else is no value
        assertThat(loaded).isEqualTo(new Queue(List.of(), Optional.empty(), "nobody"));
    }

    @Test
    void aChangeWithANullInAnEntryOfAListIsRefused() {
        SettingsStore store = store();
        Queue withNull = new Queue(List.of(new Song(null, 1, new Play(0, false), List.of(), Optional.empty())),
                Optional.empty(), "me");

        assertThatThrownBy(() -> store.update(QUEUE, q -> withNull))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("songs holds a null");
        assertThat(store.get(QUEUE).owner()).isEqualTo("nobody");
    }

    @Test
    void unknownKeysAreFoundAtAnyDepthAndSkipped() throws IOException {
        String file = """
                songs:
                - title: B
                  rating: 2
                  eligible: true
                  play: {count: 3, loved: false, skipped: 1}
                  tags: [{name: x, weight: 1, colour: red}]
                  extra: [{name: y, weight: 0, old: 1}]
                later: null
                owner: me
                removed: 1
                """;
        Files.writeString(queueFile(), file);

        assertThat(SettingsFiles.unknownKeys(SettingsFiles.mapper().readTree(file), Queue.class)).containsExactly(
                "songs[0].eligible", "songs[0].play.skipped", "songs[0].tags[0].colour", "songs[0].extra[0].old",
                "removed");
        // the values around them load; the file stays as it is
        assertThat(store().get(QUEUE)).isEqualTo(new Queue(List.of(new Song("B", 2, new Play(3, false),
                List.of(new Tag("x", 1)), Optional.of(List.of(new Tag("y", 0))))), Optional.empty(), "me"));
        assertThat(Files.readString(queueFile())).isEqualTo(file);
    }

    @Test
    void aSetIsWrittenInAFixedOrder() throws IOException {
        SettingsArea.Global<Sets> area = new SettingsArea.Global<>("sets", Sets.class, new Sets(Set.of(), Set.of()));
        SettingsStore store = store();
        store.update(area, s -> new Sets(Set.of("delta", "alpha", "Charlie", "bravo", "echo"),
                Set.of(Transition.FADE_IN, Transition.NONE, Transition.CROSSFADE)));
        store.close();

        // texts in their natural order, enums in the order of their constants — the same in every run
        assertThat(Files.readString(prefs.resolve("sets.yaml")).replace("\r\n", "\n")).isEqualTo("""
                words:
                - Charlie
                - alpha
                - bravo
                - delta
                - echo
                transitions:
                - NONE
                - CROSSFADE
                - FADE_IN
                """);
    }

    /** methods that look like getters, derived from the components */
    record Station(String title, Optional<String> url) {
        public boolean isFolder() {
            return url.isEmpty();
        }

        public String getShown() {
            return title.toUpperCase();
        }
    }

    record Stations(List<@Valid Station> items, int count) {
        public boolean isEmpty() {
            return items.isEmpty();
        }
    }

    @Test
    void aFileHoldsTheComponentsOfTheRecordsOnly() throws IOException {
        SettingsArea.Global<Stations> area =
                new SettingsArea.Global<>("stations", Stations.class, new Stations(List.of(), 0));
        SettingsStore store = store();
        Stations changed = store.update(area, s -> new Stations(
                List.of(new Station("Radio", Optional.empty()), new Station("FM4", Optional.of("http://fm4"))), 2));
        store.close();

        assertThat(Files.readString(prefs.resolve("stations.yaml")).replace("\r\n", "\n")).isEqualTo("""
                items:
                - title: Radio
                  url: null
                - title: FM4
                  url: http://fm4
                count: 2
                """);
        assertThat(store().get(area)).isEqualTo(changed);
    }

    @Test
    void whatIsWrittenIsLoadedAgain() {
        SettingsStore store = store();
        TestSettings changed = store.update(AREA, s -> new TestSettings(
                new Audio(0, Transition.CROSSFADE, Duration.ofMillis(1500)),
                new Library(List.of(Path.of("C:\\Users\\Harald\\Music"), Path.of("D:\\")), false,
                        Set.of("ARTIST", "COMPOSER")),
                new Range(2, 2), 1, "Küche \"oben\""));
        store.close();

        assertThat(store().get(AREA)).isEqualTo(changed);
    }

    // =================================================================================================================
    // Values that may be absent, ids
    // =================================================================================================================

    record Extras(Optional<Path> playlistFolder, @Min(10) OptionalInt maxLength, Optional<String> marker, UUID id) {
        static final Extras DEFAULTS = new Extras(Optional.of(Path.of("playlists")), OptionalInt.of(2500),
                Optional.empty(), UUID.fromString("1b10108f-e667-47fb-9987-fb59ee7a0fb0"));
    }

    static final SettingsArea.Global<Extras> EXTRAS =
            new SettingsArea.Global<>("extras", Extras.class, Extras.DEFAULTS);

    @Test
    void absentValuesAndIdsAreWrittenAndLoaded() throws IOException {
        SettingsStore store = store();
        Extras changed = store.update(EXTRAS, e -> new Extras(Optional.empty(), OptionalInt.empty(),
                Optional.of(".noscan"), UUID.fromString("00000000-0000-0000-0000-000000000001")));
        store.close();

        assertThat(Files.readString(prefs.resolve("extras.yaml")).replace("\r\n", "\n")).isEqualTo("""
                playlistFolder: null
                maxLength: null
                marker: .noscan
                id: 00000000-0000-0000-0000-000000000001
                """);
        assertThat(store().get(EXTRAS)).isEqualTo(changed);
    }

    @Test
    void aConstraintAppliesToThePresentValue() throws IOException {
        Files.writeString(prefs.resolve("extras.yaml"), "maxLength: 5\nid: not-a-uuid\n");

        assertThat(store().get(EXTRAS)).isEqualTo(Extras.DEFAULTS);
        assertThatThrownBy(() -> store().update(EXTRAS, e -> new Extras(e.playlistFolder(), OptionalInt.of(9),
                e.marker(), e.id()))).isInstanceOf(IllegalStateException.class);
    }

    // =================================================================================================================
    // Players
    // =================================================================================================================

    record Overrides(Optional<Boolean> playWholeAlbum) { }

    @Test
    void anOptionalYesNoIsNotSetOrSet() {
        SettingsArea.PerPlayer<Overrides> area =
                new SettingsArea.PerPlayer<>("overrides", Overrides.class, device -> new Overrides(Optional.empty()));
        SettingsStore store = store();
        store.open(area, RADIO, DeviceProfile.CLIENT);
        store.update(area, RADIO, o -> new Overrides(Optional.of(false)));
        store.close();

        assertThat(store().open(area, RADIO, DeviceProfile.CLIENT)).isEqualTo(new Overrides(Optional.of(false)));
    }

    @Test
    void aPlayersDefaultsDependOnItsDevice() {
        SettingsStore store = store();

        assertThat(store.open(PLAYER, RADIO, DeviceProfile.CLIENT)).isEqualTo(new Tone(50, 50));
        assertThat(store.open(PLAYER, PlayerId.of("00:04:20:00:00:01"), BOOM)).isEqualTo(new Tone(0, 50));
    }

    @Test
    void aPlayerMustBeOpenedFirst() {
        SettingsStore store = store();

        assertThatThrownBy(() -> store.get(PLAYER, RADIO)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> store.update(PLAYER, RADIO, t -> t)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aPlayersFileCarriesItsId() throws IOException {
        SettingsStore store = store();
        store.open(PLAYER, RADIO, DeviceProfile.CLIENT);

        Tone after = store.update(PLAYER, RADIO, t -> new Tone(10, 40));
        store.close();

        assertThat(events).containsExactly(new SettingsChanged.PerPlayer<>(RADIO, PLAYER,
                new Tone(50, 50), after));
        Path file = prefs.resolve("players/00-04-20-2b-05-91/player.yaml");
        assertThat(Files.readString(file).replace("\r\n", "\n")).isEqualTo("""
                id: 00:04:20:2b:05:91
                bass: 10
                volume: 40
                """);
        assertThat(store().open(PLAYER, RADIO, BOOM)).isEqualTo(after);
    }

    @Test
    void anIdOfDigitsOnlyStaysAString() {
        PlayerId digits = PlayerId.of("00:04:20:12:34:56");
        SettingsStore store = store();
        store.open(PLAYER, digits, DeviceProfile.CLIENT);
        store.update(PLAYER, digits, t -> new Tone(10, 40));
        store.close();

        assertThat(store().open(PLAYER, digits, DeviceProfile.CLIENT)).isEqualTo(new Tone(10, 40));
    }

    @Test
    void aFileOfAnotherPlayerIsSkipped() throws IOException {
        Files.createDirectories(prefs.resolve("players/00-04-20-2b-05-91"));
        Files.createDirectories(prefs.resolve("players/00-04-20-00-00-02"));
        Files.writeString(prefs.resolve("players/00-04-20-2b-05-91/player.yaml"), "id: 00:04:20:00:00:01\nbass: 10\n");
        Files.writeString(prefs.resolve("players/00-04-20-00-00-02/player.yaml"), "bass: 10\n");

        SettingsStore store = store();

        assertThat(store.open(PLAYER, RADIO, DeviceProfile.CLIENT)).isEqualTo(new Tone(50, 50));
        assertThat(store.open(PLAYER, PlayerId.of("00:04:20:00:00:02"), DeviceProfile.CLIENT))
                .isEqualTo(new Tone(50, 50));
        // not written back over: the file stays for whoever repairs it
        assertThat(Files.readString(prefs.resolve("players/00-04-20-2b-05-91/player.yaml")))
                .isEqualTo("id: 00:04:20:00:00:01\nbass: 10\n");
    }

    @Test
    void forgetDeletesThePlayersFileAndItsWaitingWrite() throws InterruptedException {
        SettingsStore store = store();
        Path file = prefs.resolve("players/00-04-20-2b-05-91/player.yaml");
        store.open(PLAYER, RADIO, DeviceProfile.CLIENT);
        store.update(PLAYER, RADIO, t -> new Tone(10, 40));
        store.close();
        assertThat(file).exists();

        SettingsStore next = store();
        next.open(PLAYER, RADIO, DeviceProfile.CLIENT);
        next.update(PLAYER, RADIO, t -> new Tone(20, 40));
        next.forget(RADIO);

        assertThat(file).doesNotExist();
        assertThatThrownBy(() -> next.get(PLAYER, RADIO)).isInstanceOf(IllegalStateException.class);
        Thread.sleep(SettingsStore.QUIET.multipliedBy(2));
        assertThat(file).doesNotExist();
        assertThat(file.getParent()).doesNotExist();
        assertThat(next.open(PLAYER, RADIO, DeviceProfile.CLIENT)).isEqualTo(new Tone(50, 50));
    }

    // =================================================================================================================
    // Listening
    // =================================================================================================================

    static class Listeners {
        final List<Object> testSettings = new ArrayList<>();
        final List<Object> tones = new ArrayList<>();
        final List<Object> all = new ArrayList<>();

        @EventListener
        void onTestSettings(SettingsChanged.Global<TestSettings> event) {
            testSettings.add(event.after().itemsPerPage());
        }

        @EventListener
        void onTone(SettingsChanged.PerPlayer<Tone> event) {
            tones.add(event.after().bass());
        }

        @EventListener
        void onAll(SettingsChanged.Global<?> event) {
            all.add(event);
        }
    }

    @Test
    void aListenerGetsTheChangesOfItsArea() {
        try (var context = new AnnotationConfigApplicationContext(Listeners.class)) {
            SettingsStore store = new SettingsStore(prefs, validator, context);
            stores.add(store);
            store.update(AREA, s -> s.withItemsPerPage(20));
            store.update(OTHER, t -> new Tone(5, 5));
            store.open(PLAYER, RADIO, DeviceProfile.CLIENT);
            store.update(PLAYER, RADIO, t -> new Tone(7, 7));

            Listeners listeners = context.getBean(Listeners.class);
            assertThat(listeners.testSettings).containsExactly(20);
            assertThat(listeners.tones).containsExactly(7);
            assertThat(listeners.all).hasSize(2);
        }
    }

    // =================================================================================================================
    // Areas
    // =================================================================================================================

    record Unmarked(Range range) { }

    record WithMap(Map<String, Object> values) { }

    record WithObject(Object value) { }

    record UnmarkedList(List<Range> ranges) { }

    record MarkedList(List<@Valid Range> ranges) { }

    record Boxed(Integer value) { }

    record OptionalRecord(Optional<Range> range) { }

    @Test
    void anAreaHoldsOnlyDeclaredTypedSettings() {
        assertThatThrownBy(() -> new SettingsArea.Global<>("x", Unmarked.class, new Unmarked(new Range(1, 2))))
                .hasMessageContaining("@Valid");
        assertThatThrownBy(() -> new SettingsArea.Global<>("x", WithMap.class, new WithMap(Map.of())))
                .hasMessageContaining("not a settings type");
        assertThatThrownBy(() -> new SettingsArea.Global<>("x", WithObject.class, new WithObject(1)))
                .hasMessageContaining("not a settings type");
        assertThatThrownBy(() -> new SettingsArea.Global<>("x", Boxed.class, new Boxed(1)))
                .hasMessageContaining("not a settings type");
        assertThatThrownBy(() -> new SettingsArea.Global<>("x", OptionalRecord.class,
                new OptionalRecord(Optional.empty()))).hasMessageContaining("optional record");
        assertThatThrownBy(() -> new SettingsArea.Global<>("x", UnmarkedList.class, new UnmarkedList(List.of())))
                .hasMessageContaining("@Valid");
        new SettingsArea.Global<>("x", MarkedList.class, new MarkedList(List.of()));
    }

    @Test
    void theIdIsAPathBelowThePrefs() {
        new SettingsArea.Global<>("plugins/datetime", Tone.class, new Tone(0, 0));
        for (String id : List.of("", "Server", "../server", "/server", "plugins/", "server.yaml"))
            assertThatThrownBy(() -> new SettingsArea.Global<>(id, Tone.class, new Tone(0, 0)))
                    .as(id).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void twoAreasCannotShareAFile() {
        SettingsStore store = store();
        store.get(AREA);

        assertThatThrownBy(() -> store.get(new SettingsArea.Global<>("server", Tone.class, new Tone(0, 0))))
                .isInstanceOf(IllegalStateException.class);
    }
}
