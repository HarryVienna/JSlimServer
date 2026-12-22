package net.haraldkreuzer.jslimserver.core.settings;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.With;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * The settings of the server (Perl: the server prefs of Slim::Utils::Prefs init). Stored in
 * {@code prefs/server.yaml}; the LMS names exist only in control. The settings of the library are its own
 * (LibrarySettings of core.library).
 */
@With
public record ServerSettings(@Label("SETTINGS_IDENTITY") @Help("SETTINGS_IDENTITY_DESC") @Valid Identity identity,
                             @Label("SETTINGS_QUEUE") @Help("SETTINGS_QUEUE_DESC") @Valid Queue queue,
                             @Label("SETTINGS_STREAMING") @Help("SETTINGS_STREAMING_DESC") @Valid Streaming streaming,
                             @Label("SETTINGS_TEXT") @Help("SETTINGS_TEXT_DESC") @Valid Text text,
                             @Valid Cli cli, @Valid Plugins plugins,
                             @Label("SETTINGS_RANDOMMIX") @Help("SETTINGS_RANDOMMIX_DESC") @Valid RandomMix randomMix) {

    public static final ServerSettings DEFAULTS = new ServerSettings(
            // a new id for a new server; written with the first start, and back at once if it is missing
            new Identity(Optional.empty(), UUID.randomUUID()),
            // Perl: maxPlaylistLength / useBalancedShuffle depend on canDBHighMem; the reference LMS has it
            new Queue(OptionalInt.of(2500), true, false, false),
            new Streaming(Duration.ofSeconds(3), true),
            new Text("EN", "%A, %B |%d, %Y", "%m/%d/%Y", "|%I:%M %p", List.of(
                    "TITLE",
                    "DISC-TRACKNUM. TITLE",
                    "TRACKNUM. TITLE",
                    "TRACKNUM. ARTIST - TITLE",
                    "TRACKNUM. TITLE (ARTIST)",
                    "TRACKNUM. TITLE - ARTIST - ALBUM",
                    "TRACKNUM. TITLE from ALBUM by ARTIST",
                    "TITLE (ARTIST)",
                    "ARTIST - TITLE"), Duration.ofSeconds(1), false, false),
            // Perl: the migration of plugin.cli — cliport 9090
            new Cli(9090),
            // Perl: install.xml defaultState — the shipped plugins are on
            new Plugins(Set.of(), Set.of()),
            // Perl: the migration of plugin.randomplay — 10 new, 10 old tracks, continuous, no genre excluded
            new RandomMix(10, 10, true, Set.of()));

    public static final SettingsArea.Global<ServerSettings> AREA =
            new SettingsArea.Global<>("server", ServerSettings.class, DEFAULTS);

    /**
     * Who the server is towards players and apps.
     *
     * @param name the name of the library, empty for the host name (Perl: libraryname); what players and apps call
     *             the server
     * @param uuid its id (Perl: the server pref server_uuid); not a setting anyone changes — resetting the settings,
     *             once there is such a thing, must keep it
     */
    @With
    public record Identity(@Label("SETTINGS_LIBRARY_NAME") Optional<String> name, @Hidden @NotNull UUID uuid) {
    }

    /**
     * Random Mix (Perl: the prefs of Slim::Plugin::RandomPlay, namespace plugin.randomplay; a function of the core
     * here, so not in a file of its own).
     *
     * @param newTracks      how many tracks a track or year mix keeps ahead of the playing one (Perl: newtracks)
     * @param oldTracks      how many played tracks stay in the queue (Perl: oldtracks)
     * @param continuous     the mix goes on with new tracks as the queue plays (Perl: continuous)
     * @param excludedGenres the names of the genres no mix takes tracks from, for every kind of mix; new genres are in
     *                       (Perl: exclude_genres)
     */
    @With
    public record RandomMix(@Label("SETTINGS_RANDOMMIX_NEW") @Help("SETTINGS_RANDOMMIX_NEW_DESC")
                            @Min(1) @Max(100) int newTracks,
                            @Label("SETTINGS_RANDOMMIX_OLD") @Help("SETTINGS_RANDOMMIX_OLD_DESC")
                            @Min(0) @Max(100) int oldTracks,
                            @Label("SETTINGS_RANDOMMIX_CONTINUOUS") @Help("SETTINGS_RANDOMMIX_CONTINUOUS_DESC")
                            boolean continuous,
                            @NotNull Set<String> excludedGenres) {
        public RandomMix {
            excludedGenres = Set.copyOf(excludedGenres);
        }
    }

    /**
     * The play queue.
     *
     * @param maxLength         at most so many tracks, empty for no limit (Perl: maxPlaylistLength, 0 = none)
     * @param balancedShuffle   Perl: useBalancedShuffle
     * @param reshuffleOnRepeat Perl: reshuffleOnRepeat
     * @param saveShuffled      a saved playlist keeps the shuffled order (Perl: saveShuffled)
     */
    @With
    public record Queue(@Label("SETTINGS_QUEUE_MAX_LENGTH") @Help("SETTINGS_QUEUE_MAX_LENGTH_DESC")
                        @Min(10) OptionalInt maxLength,
                        @Label("SETTINGS_QUEUE_BALANCED_SHUFFLE") boolean balancedShuffle,
                        @Label("SETTINGS_QUEUE_RESHUFFLE") boolean reshuffleOnRepeat,
                        @Label("SETTINGS_QUEUE_SAVE_SHUFFLED") boolean saveShuffled) {
    }

    /**
     * @param buffer             how much of a remote stream is buffered before it plays (Perl: bufferSecs)
     * @param preferNativeFormat play a format the player decodes itself before transcoding (Perl: prioritizeNative)
     */
    @With
    public record Streaming(@Label("SETTINGS_STREAMING_BUFFER") @DurationMin(seconds = 3) @DurationMax(seconds = 30)
                            Duration buffer,
                            @Label("SETTINGS_STREAMING_NATIVE") @Help("SETTINGS_STREAMING_NATIVE_DESC")
                            boolean preferNativeFormat) {
    }

    /**
     * Language and formats. The date and time formats keep the strftime form of the LMS ({@code |} = without a
     * leading zero): they are content users pick from the LMS lists; the date service turns them into Java formats.
     *
     * @param language       Perl: language
     * @param longDate       Perl: longdateFormat
     * @param shortDate      Perl: shortdateFormat
     * @param time           Perl: timeFormat
     * @param titleFormats   Perl: titleFormat
     * @param messageDuration how long a short message stays on a player's display (Perl: displaytexttimeout)
     * @param showArtist     the artist after the title in the lists of a player's display (Perl: showArtist)
     * @param showYear       the year after the album in those lists (Perl: showYear)
     */
    @With
    public record Text(@Label("SETTINGS_TEXT_LANGUAGE") @Pattern(regexp = "[A-Z]{2}(_[A-Z]{2})?") String language,
                       @Label("SETTINGS_TEXT_LONG_DATE") String longDate,
                       @Label("SETTINGS_TEXT_SHORT_DATE") String shortDate,
                       @Label("SETTINGS_TEXT_TIME") String time,
                       @Label("SETTINGS_TEXT_TITLE_FORMATS") @Help("SETTINGS_TEXT_TITLE_FORMATS_DESC")
                       @NotEmpty List<String> titleFormats,
                       @Label("SETTINGS_TEXT_MESSAGE_DURATION") @Help("SETTINGS_ON_PLAYER_DISPLAY")
                       @DurationMin(seconds = 0) Duration messageDuration,
                       @Label("SETTINGS_TEXT_SHOW_ARTIST") @Help("SETTINGS_ON_PLAYER_DISPLAY") boolean showArtist,
                       @Label("SETTINGS_TEXT_SHOW_YEAR") @Help("SETTINGS_ON_PLAYER_DISPLAY") boolean showYear) {
        public Text {
            titleFormats = List.copyOf(titleFormats);
        }
    }

    /**
     * The command line interface on TCP (Perl: Slim::Plugin::CLI).
     *
     * @param port the port, 0 for none (Perl: plugin.cli cliport, 1024–65535; Perl has no "off" but disabling the
     *             plugin)
     */
    @With
    public record Cli(int port) {

        @AssertTrue(message = "SETTINGS_ERROR_CLI_PORT")
        boolean isPortValid() {
            return port == 0 || (port >= 1024 && port <= 65535);
        }
    }

    /**
     * The plugins the user switched on or off (Perl: Slim::Utils::PluginManager, prefs/plugin/state.prefs). A plugin
     * in neither set has its default (Perl: install.xml defaultState). A change takes effect at the next start.
     *
     * @param enabled  the ids of the plugins switched on
     * @param disabled the ids of the plugins switched off
     */
    @With
    public record Plugins(Set<String> enabled, Set<String> disabled) {

        public Plugins {
            enabled = Set.copyOf(enabled);
            disabled = Set.copyOf(disabled);
        }

        @AssertTrue(message = "SETTINGS_ERROR_PLUGIN_ON_AND_OFF")
        boolean isEitherOnOrOff() {
            return enabled.stream().noneMatch(disabled::contains);
        }

        /** on: switched on, or on by default and not switched off */
        public boolean on(String id, boolean byDefault) {
            if (enabled.contains(id)) return true;
            if (disabled.contains(id)) return false;
            return byDefault;
        }

        /** the choice of the user, kept when the default of the plugin changes */
        public Plugins switched(String id, boolean on) {
            Set<String> newEnabled = new HashSet<>(enabled);
            Set<String> newDisabled = new HashSet<>(disabled);
            (on ? newEnabled : newDisabled).add(id);
            (on ? newDisabled : newEnabled).remove(id);
            return new Plugins(newEnabled, newDisabled);
        }
    }
}
