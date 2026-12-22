package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.With;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.nio.file.Path;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The settings of the library (Perl: the server prefs of the library, the scanner and browsing, and the prefs of
 * Slim::Plugin::Rescan): what goes into it, when it is scanned again, how it is shown. Stored in
 * {@code prefs/library.yaml}; the LMS names exist only in control. The name of the library is the server's
 * (ServerSettings.Identity).
 */
@With
public record LibrarySettings(@Label("SETTINGS_LIBRARY") @Help("SETTINGS_LIBRARY_DESC") @Valid Library library,
                              @Label("SETTINGS_RESCAN") @Help("SETTINGS_RESCAN_DESC") @Valid Rescan rescan,
                              @Label("SETTINGS_BROWSE") @Help("SETTINGS_BROWSE_DESC") @Valid Browse browse) {

    private static final Path MUSIC = Path.of(System.getProperty("user.home"), "Music");

    public static final LibrarySettings DEFAULTS = new LibrarySettings(
            new Library(List.of(MUSIC), Optional.of(MUSIC.resolve("Playlists")), "", Optional.empty(), true, false,
                    true, List.of("The", "El", "La", "Los", "Las", "Le", "Les"), true, ";", Optional.empty()),
            // Perl: the migration of plugin.rescan — 9:00, off, look for changes
            new Rescan(LocalTime.of(9, 0), false, ScanType.CHANGES),
            new Browse(50, 100, false, false, Set.of(), true, true, Browse.JiveAlbumSort.ALBUM, true,
                    Browse.TouchToPlay.PROTECT_UNLESS_RADIO));

    public static final SettingsArea.Global<LibrarySettings> AREA =
            new SettingsArea.Global<>("library", LibrarySettings.class, DEFAULTS);

    /**
     * What goes into the library.
     *
     * @param folders              the music folders (Perl: mediadirs); everything in them is music — no folder
     *                             options per media type, Perl's ignoreIn…Scan; not checked for
     *                             existence — a drive that is not plugged in keeps its folder
     * @param playlistFolder       Perl: playlistdir
     * @param ignoredFolders       folders whose name matches this pattern are skipped, empty for none (Perl:
     *                             ignoreDirRE)
     * @param skipMarkerFile       a folder holding a file of this name is skipped (Perl: skipsentinel)
     * @param groupDiscs           Perl: groupdiscs
     * @param tpe2AsAlbumArtist    TPE2 is the album artist, not the band (Perl: useTPE2AsAlbumArtist, bug 8001)
     * @param detectVariousArtists Perl: variousArtistAutoIdentification
     * @param ignoredArticles      articles left out when sorting (Perl: ignoredarticles)
     * @param precacheArtwork      Perl: precacheArtwork
     * @param splitList            the separators of several values in one tag (artists, genres), separated by spaces;
     *                             empty: no splitting (Perl: splitList)
     * @param variousArtistsName   the name of the artist of compilations, empty for VARIOUSARTISTS in the language
     *                             of the server (Perl: variousArtistsString)
     */
    @With
    public record Library(@Label("SETTINGS_LIBRARY_FOLDERS") List<Path> folders,
                          @Label("SETTINGS_LIBRARY_PLAYLIST_FOLDER") Optional<Path> playlistFolder,
                          @Label("SETTINGS_LIBRARY_IGNORED_FOLDERS") @Help("SETTINGS_LIBRARY_IGNORED_FOLDERS_DESC")
                          String ignoredFolders,
                          @Label("SETTINGS_LIBRARY_SKIP_MARKER") @Help("SETTINGS_LIBRARY_SKIP_MARKER_DESC")
                          Optional<String> skipMarkerFile,
                          @Label("SETTINGS_LIBRARY_GROUP_DISCS") @Help("SETTINGS_REBUILDS_LIBRARY") boolean groupDiscs,
                          @Label("SETTINGS_LIBRARY_TPE2") @Help("SETTINGS_LIBRARY_TPE2_DESC") boolean tpe2AsAlbumArtist,
                          @Label("SETTINGS_LIBRARY_DETECT_VA") boolean detectVariousArtists,
                          @Label("SETTINGS_LIBRARY_IGNORED_ARTICLES") @Help("SETTINGS_LIBRARY_IGNORED_ARTICLES_DESC")
                          List<String> ignoredArticles,
                          @Label("SETTINGS_LIBRARY_PRECACHE_ARTWORK") boolean precacheArtwork,
                          @Label("SETTINGS_LIBRARY_SPLIT_LIST") @Help("SETTINGS_LIBRARY_SPLIT_LIST_DESC")
                          @NotNull String splitList,
                          @Label("SETTINGS_LIBRARY_VA_NAME") @Help("SETTINGS_LIBRARY_VA_NAME_DESC")
                          Optional<String> variousArtistsName) {
        public Library {
            folders = List.copyOf(folders);
            ignoredArticles = List.copyOf(ignoredArticles);
        }

        // the messages of the rules are string tokens, translated for a client
        @AssertTrue(message = "SETTINGS_ERROR_FOLDER_TWICE")
        boolean isEachFolderOnce() {
            return folders.stream().distinct().count() == folders.size();
        }

        @AssertTrue(message = "SETTINGS_ERROR_FOLDER_ABSOLUTE")
        boolean isEachFolderAbsolute() {
            return folders.stream().allMatch(Path::isAbsolute);
        }

        @AssertTrue(message = "SETTINGS_ERROR_PLAYLIST_FOLDER_ABSOLUTE")
        boolean isPlaylistFolderAbsolute() {
            return playlistFolder.map(Path::isAbsolute).orElse(true);
        }

        @AssertTrue(message = "SETTINGS_ERROR_IGNORED_FOLDERS")
        boolean isIgnoredFoldersValid() {
            try {
                Pattern.compile(ignoredFolders);
                return true;
            } catch (PatternSyntaxException e) {
                return false;
            }
        }

    }

    /**
     * The scheduled rescan (Perl: the prefs of Slim::Plugin::Rescan, namespace plugin.rescan; a function of the
     * library here, so not in a file of its own).
     *
     * @param time      when the scan runs each day, to the minute (Perl: time, seconds after midnight)
     * @param scheduled the scan runs each day (Perl: scheduled)
     * @param type      what is scanned (Perl: type)
     */
    @With
    public record Rescan(@Label("SETTINGS_RESCAN_TIME") @NotNull LocalTime time,
                         @Label("SETTINGS_RESCAN_SCHEDULED") boolean scheduled,
                         @Label("SETTINGS_RESCAN_TYPE") @NotNull ScanType type) {
    }

    /**
     * How the library is shown.
     *
     * @param itemsPerPage        Perl: itemsPerPage
     * @param newMusicLimit       how many albums "new music" shows (Perl: browseagelimit)
     * @param searchSubstring     search within words, not only at their start (Perl: searchSubString)
     * @param unifiedArtistsList  Perl: useUnifiedArtistsList
     * @param rolesInArtists      further roles that count as artists (Perl: composerInArtists, conductorInArtists,
     *                            bandInArtists)
     * @param filterAlbumsByGenre the albums of an artist reached through a genre are those of the genre (Perl:
     *                            !noGenreFilter)
     * @param filterAlbumsByRole  the same for the role (Perl: !noRoleFilter)
     * @param jiveAlbumSort       Perl: jivealbumsort
     * @param playWholeAlbum      playing a track of a list plays the whole list; the player's setting goes first
     *                            (Perl: playtrackalbum)
     * @param touchToPlay         when a touch on a track does not replace the queue; the player's setting goes first
     *                            (Perl: defeatDestructiveTouchToPlay)
     */
    @With
    public record Browse(@Label("SETTINGS_BROWSE_ITEMS_PER_PAGE") @Min(1) int itemsPerPage,
                         @Label("SETTINGS_BROWSE_NEW_MUSIC") @Min(1) int newMusicLimit,
                         @Label("SETTINGS_BROWSE_SEARCH_SUBSTRING") boolean searchSubstring,
                         @Label("SETTINGS_BROWSE_UNIFIED_ARTISTS") boolean unifiedArtistsList,
                         @Label("SETTINGS_BROWSE_ROLES_IN_ARTISTS") Set<ContributorRole> rolesInArtists,
                         @Label("SETTINGS_BROWSE_GENRE_FILTER") @Help("SETTINGS_BROWSE_GENRE_FILTER_DESC")
                         boolean filterAlbumsByGenre,
                         @Label("SETTINGS_BROWSE_ROLE_FILTER") @Help("SETTINGS_BROWSE_ROLE_FILTER_DESC")
                         boolean filterAlbumsByRole,
                         @Label("SETTINGS_BROWSE_JIVE_ALBUM_SORT") JiveAlbumSort jiveAlbumSort,
                         @Label("SETTINGS_PLAY_WHOLE_ALBUM") @Help("SETTINGS_PLAY_WHOLE_ALBUM_DESC") boolean playWholeAlbum,
                         @Label("SETTINGS_TOUCH_TO_PLAY") @Help("SETTINGS_TOUCH_TO_PLAY_DESC") TouchToPlay touchToPlay) {

        /** The roles a user may add to the artists (Perl: Slim::Schema artistOnlyRoles) */
        public static final Set<ContributorRole> OPTIONAL_ARTIST_ROLES =
                Set.copyOf(EnumSet.of(ContributorRole.COMPOSER, ContributorRole.CONDUCTOR, ContributorRole.BAND));

        public Browse {
            rolesInArtists = Set.copyOf(rolesInArtists);
        }

        @AssertTrue(message = "SETTINGS_ERROR_ROLES_IN_ARTISTS")
        boolean isRolesInArtistsOptional() {
            return OPTIONAL_ARTIST_ROLES.containsAll(rolesInArtists);
        }

        /** The browse settings with the role added to or removed from the artists */
        public Browse withRoleInArtists(ContributorRole role, boolean inArtists) {
            Set<ContributorRole> roles = new HashSet<>(rolesInArtists);
            if (inArtists) roles.add(role);
            else roles.remove(role);
            return withRolesInArtists(roles);
        }

        /** Perl: jivealbumsort */
        public enum JiveAlbumSort {
            @Label("SETTINGS_SORT_ALBUM") ALBUM(AlbumSort.ALBUM),
            @Label("SETTINGS_SORT_ARTIST_ALBUM") ARTIST_ALBUM(AlbumSort.ARTISTALBUM),
            @Label("SETTINGS_SORT_ARTFLOW") ARTFLOW(AlbumSort.ARTFLOW);

            private final AlbumSort order;

            JiveAlbumSort(AlbumSort order) {
                this.order = order;
            }

            /** the order of the albums this setting stands for */
            public AlbumSort order() {
                return order;
            }
        }

        /** Perl: XMLBrowser _defeatDestructiveTouchToPlay */
        public enum TouchToPlay {
            /** a touch replaces the queue */
            @Label("SETTINGS_TTP_REPLACE") REPLACE,
            /** a touch never replaces the queue */
            @Label("SETTINGS_TTP_PROTECT") PROTECT,
            /** protect a queue of more than one track */
            @Label("SETTINGS_TTP_LONG_QUEUE") PROTECT_LONG_QUEUE,
            /** protect a queue of more than one track while playing */
            @Label("SETTINGS_TTP_PLAYING_LONG_QUEUE") PROTECT_WHILE_PLAYING_LONG_QUEUE,
            /** protect while playing, unless the current track is a radio stream */
            @Label("SETTINGS_TTP_UNLESS_RADIO") PROTECT_UNLESS_RADIO
        }
    }
}
