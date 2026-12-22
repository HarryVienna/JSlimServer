package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole.ALBUMARTIST;
import static net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole.BAND;
import static net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole.COMPOSER;
import static net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole.TRACKARTIST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Which contributor roles count as artists, by the settings (Perl: Queries.pm albumsQuery, artistsQuery,
 * _getTagDataForTracks, Slim::Schema artistOnlyRoles). Role ids: ARTIST 1, COMPOSER 2, CONDUCTOR 3, BAND 4,
 * ALBUMARTIST 5, TRACKARTIST 6; "all roles" is in the order of contributorRoles (sorted by name).
 */
class ContributorServiceRolesTest {

    private LibrarySettings settings = LibrarySettings.DEFAULTS;
    private ContributorService service;

    @BeforeEach
    void setUp() {
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(LibrarySettings.AREA)).thenAnswer(invocation -> settings);
        service = new ContributorService(null, null, store, TestTexts.TRANSLATIONS, new SortText(store));
    }

    private void unified() {
        settings = settings.withBrowse(settings.browse().withUnifiedArtistsList(true));
    }

    private void inArtists(ContributorRole role) {
        settings = settings.withBrowse(settings.browse().withRoleInArtists(role, true));
    }

    @Test
    void theArtistIsEveryRoleWithoutUnifiedList() {
        assertThat(service.artistRoles(null)).containsExactly(5, 1, 4, 2, 3, 6);
        assertThat(service.artistRoles(List.of(ALBUMARTIST))).containsExactly(5, 1);
        assertThat(service.artistRoles(List.of(COMPOSER, BAND))).containsExactly(2, 4);
        // no roles given: empty counts the same as null
        assertThat(service.artistRoles(List.of())).containsExactly(5, 1, 4, 2, 3, 6);
    }

    @Test
    void theArtistWithUnifiedListAddsTheRolesShownInArtists() {
        unified();
        inArtists(ContributorRole.COMPOSER);
        assertThat(service.artistRoles(null)).containsExactly(1, 6, 5, 2);
        // ALBUMARTIST stays alone with the unified list
        assertThat(service.artistRoles(List.of(ALBUMARTIST))).containsExactly(5);
    }

    @Test
    void theArtistsListUsesArtistOnlyRolesWithUnifiedList() {
        assertThat(service.listedArtistRoles(null)).containsExactly(5, 1, 4, 2, 3, 6);
        assertThat(service.listedArtistRoles(List.of(ALBUMARTIST))).containsExactly(5, 1);

        unified();
        inArtists(ContributorRole.COMPOSER);
        assertThat(service.listedArtistRoles(null)).containsExactly(1, 2, 5);
    }

    @Test
    void theArtistsListWithEveryOptionalRoleShownLeavesOutTheTrackArtist() {
        unified();
        Browse.OPTIONAL_ARTIST_ROLES.forEach(this::inArtists);
        // Perl would drop the constraint with trackartistInArtists too — a pref no settings page offers; the
        // optional artist roles are COMPOSER, CONDUCTOR and BAND
        assertThat(service.listedArtistRoles(null)).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void theArtistsOfAnAlbumPutTheGivenRoleFirst() {
        assertThat(service.albumArtistsRoles(null)).containsExactly(1, 5);
        assertThat(service.albumArtistsRoles(List.of(COMPOSER))).containsExactly(2, 1, 5);
        assertThat(service.albumArtistsRoles(List.of(TRACKARTIST))).containsExactly(6, 1, 5);
        // Perl keeps the last occurrence: a role already in the list keeps its place
        assertThat(service.albumArtistsRoles(List.of(ALBUMARTIST))).containsExactly(1, 5);
    }

    @Test
    void theArtistsOfAnAlbumShowTheRolesInArtistsOnlyWithUnifiedList() {
        inArtists(ContributorRole.BAND);
        assertThat(service.albumArtistsRoles(null)).containsExactly(1, 5);
        unified();
        assertThat(service.albumArtistsRoles(null)).containsExactly(1, 5, 4);
    }
}
