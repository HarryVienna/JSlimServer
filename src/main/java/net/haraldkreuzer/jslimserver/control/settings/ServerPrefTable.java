package net.haraldkreuzer.jslimserver.control.settings;

import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.ScanType;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.JiveAlbumSort;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.INVERTED;
import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.codes;
import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.emptyAs;
import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.joined;

/**
 * The LMS names of the server settings (Perl: the server prefs of Slim::Utils::Prefs init): those of the server and
 * of the library.
 */
public final class ServerPrefTable {

    private ServerPrefTable() {
    }

    private static final LmsPrefs<ServerSettings> SERVER = LmsPrefs.of(ServerSettings.AREA);
    private static final LmsPrefs<LibrarySettings> LIBRARY = LmsPrefs.of(LibrarySettings.AREA);

    /** Perl: the keys of Slim::Music::Import %scanTypes */
    private static final Map<ScanType, String> SCAN_TYPES = Map.of(
            ScanType.CHANGES, "1rescan", ScanType.EVERYTHING, "2wipedb",
            ScanType.PLAYLISTS, "3playlist");

    /** Perl: the keys of %sortMethods in Jive albumSortSettingsMenu — the values of jivealbumsort */
    public static final Map<JiveAlbumSort, String> JIVE_ALBUM_SORT = Map.of(
            JiveAlbumSort.ALBUM, "album", JiveAlbumSort.ARTIST_ALBUM, "artistalbum", JiveAlbumSort.ARTFLOW, "artflow");

    public static final List<LmsPref<?>> ALL = List.of(
            // library
            SERVER.pref("libraryname", "identity.name", emptyAs("")),
            mediaDirs(),
            LIBRARY.pref("playlistdir", "library.playlistFolder", emptyAs("")),
            LIBRARY.pref("ignoreDirRE", "library.ignoredFolders"),
            LIBRARY.pref("skipsentinel", "library.skipMarkerFile", emptyAs("")),
            LIBRARY.pref("groupdiscs", "library.groupDiscs"),
            LIBRARY.pref("useTPE2AsAlbumArtist", "library.tpe2AsAlbumArtist"),
            LIBRARY.pref("variousArtistAutoIdentification", "library.detectVariousArtists"),
            // Perl keeps the articles as one string, separated by spaces
            LIBRARY.pref("ignoredarticles", "library.ignoredArticles", joined(" ")),
            LIBRARY.pref("precacheArtwork", "library.precacheArtwork"),
            LIBRARY.pref("splitList", "library.splitList"),
            // Perl: undef while not set
            LIBRARY.pref("variousArtistsString", "library.variousArtistsName", emptyAs(null)),
            // browse
            LIBRARY.pref("itemsPerPage", "browse.itemsPerPage"),
            LIBRARY.pref("browseagelimit", "browse.newMusicLimit"),
            LIBRARY.pref("searchSubString", "browse.searchSubstring"),
            LIBRARY.pref("useUnifiedArtistsList", "browse.unifiedArtistsList"),
            roleInArtists("composerInArtists", ContributorRole.COMPOSER),
            roleInArtists("conductorInArtists", ContributorRole.CONDUCTOR),
            roleInArtists("bandInArtists", ContributorRole.BAND),
            LIBRARY.pref("noGenreFilter", "browse.filterAlbumsByGenre", INVERTED),
            LIBRARY.pref("noRoleFilter", "browse.filterAlbumsByRole", INVERTED),
            LIBRARY.pref("jivealbumsort", "browse.jiveAlbumSort", codes(JIVE_ALBUM_SORT)),
            LIBRARY.pref("playtrackalbum", "browse.playWholeAlbum"),
            LIBRARY.pref("defeatDestructiveTouchToPlay", "browse.touchToPlay"),
            // queue
            SERVER.pref("maxPlaylistLength", "queue.maxLength", emptyAs(0)),
            SERVER.pref("useBalancedShuffle", "queue.balancedShuffle"),
            SERVER.pref("reshuffleOnRepeat", "queue.reshuffleOnRepeat"),
            SERVER.pref("saveShuffled", "queue.saveShuffled"),
            // streaming
            SERVER.pref("bufferSecs", "streaming.buffer"),
            SERVER.pref("prioritizeNative", "streaming.preferNativeFormat"),
            // text
            language(),
            SERVER.pref("longdateFormat", "text.longDate"),
            SERVER.pref("shortdateFormat", "text.shortDate"),
            SERVER.pref("timeFormat", "text.time"),
            SERVER.pref("titleFormat", "text.titleFormats"),
            SERVER.pref("displaytexttimeout", "text.messageDuration"),
            SERVER.pref("showArtist", "text.showArtist"),
            SERVER.pref("showYear", "text.showYear"),
            // identity
            SERVER.pref("server_uuid", "identity.uuid"),
            // the scheduled rescan — names of the core: only its own menus use them (Perl: plugin.rescan:time,
            // scheduled, type of Slim::Plugin::Rescan; no client knows those)
            LIBRARY.pref("rescanTime", "rescan.time"),
            LIBRARY.pref("rescanScheduled", "rescan.scheduled"),
            LIBRARY.pref("rescanType", "rescan.type", codes(SCAN_TYPES)),
            // Random Mix — the names of Slim::Plugin::RandomPlay (namespace plugin.randomplay), as clients ask for them
            SERVER.pref("plugin.randomplay:newtracks", "randomMix.newTracks"),
            SERVER.pref("plugin.randomplay:oldtracks", "randomMix.oldTracks"),
            SERVER.pref("plugin.randomplay:continuous", "randomMix.continuous"),
            excludeGenres());

    private static final Map<String, LmsPref<?>> BY_NAME =
            ALL.stream().collect(Collectors.toUnmodifiableMap(LmsPref::name, Function.identity()));

    public static Optional<LmsPref<?>> named(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    // =================================================================================================================
    // The names that are no single component
    // =================================================================================================================

    /** Perl: plugin.randomplay:exclude_genres — the names of the genres no mix takes, sorted */
    private static LmsPref<ServerSettings> excludeGenres() {
        return LmsPref.texts("plugin.randomplay:exclude_genres", ServerSettings.AREA,
                s -> s.randomMix().excludedGenres().stream().sorted().toList(),
                (s, names) -> s.withRandomMix(s.randomMix().withExcludedGenres(Set.copyOf(names))));
    }

    /** Perl: mediadirs — the music folders */
    private static LmsPref<LibrarySettings> mediaDirs() {
        return LmsPref.texts("mediadirs", LibrarySettings.AREA,
                s -> s.library().folders().stream().map(Path::toString).toList(),
                (s, dirs) -> s.withLibrary(s.library().withFolders(dirs.stream().map(Path::of).toList())));
    }

    /** Perl: <role>InArtists — one role of the set rolesInArtists each */
    private static LmsPref<LibrarySettings> roleInArtists(String name, ContributorRole role) {
        return LmsPref.flag(name, LibrarySettings.AREA, s -> s.browse().rolesInArtists().contains(role),
                (s, v) -> s.withBrowse(s.browse().withRoleInArtists(role, v)));
    }

    /** The language code, kept in capitals as Perl's strings files name it ({@code DE}) */
    private static LmsPref<ServerSettings> language() {
        return new LmsPref<>("language", ServerSettings.AREA, s -> s.text().language(),
                (s, v) -> s.withText(s.text().withLanguage(LmsPref.text(v).toUpperCase(Locale.ROOT))));
    }

}
