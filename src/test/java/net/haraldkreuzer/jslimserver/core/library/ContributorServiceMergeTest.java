package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.format.TrackTags;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The contributors of a track from its tags (Perl: Slim::Schema::_mergeAndCreateContributors, Contributor add) */
class ContributorServiceMergeTest {

    private final ContributorRepository contributors = mock(ContributorRepository.class);
    private final ContributorService service;

    ContributorServiceMergeTest() {
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        when(contributors.findByName(anyString())).thenReturn(Optional.empty());
        when(contributors.save(any())).thenAnswer(call -> call.getArgument(0));
        service = new ContributorService(contributors, null, store, TestTexts.TRANSLATIONS, new SortText(store));
    }

    private static TrackTags tags(String... keyValues) {
        Map<String, List<String>> values = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            values.computeIfAbsent(keyValues[i], key -> new ArrayList<>()).add(keyValues[i + 1]);
        }
        return new TrackTags(values);
    }

    /** role → "name (sort name, MusicBrainz id)" */
    private Map<String, List<String>> merge(TrackTags tags, Boolean compilation) {
        Map<String, List<String>> roles = new LinkedHashMap<>();
        service.mergeAndCreateContributors(tags, compilation).forEach((role, list) -> roles.put(role,
                list.stream().map(c -> c.getName() + " (" + c.getNamesort() + ", " + c.getMusicbrainzId() + ")")
                        .toList()));
        return roles;
    }

    /** Bug 2317/2638: without a compilation flag the artist beside an album artist is the track artist */
    @Test
    void theArtistBesideAnAlbumArtist_isTheTrackArtist_withItsSortName() {
        TrackTags tags = tags("ARTIST", "Sting", "ARTISTSORT", "Gordon Sumner", "ALBUMARTIST", "The Police",
                "TRACKARTIST", "Ignored", "TRACKARTISTSORT", "Ignored too");

        assertThat(merge(tags, null)).containsExactly(
                Map.entry("ALBUMARTIST", List.of("The Police (POLICE, null)")),
                Map.entry("TRACKARTIST", List.of("Sting (GORDON SUMNER, null)")));
        // an explicit "no compilation" is no compilation flag of true either
        assertThat(merge(tags, false)).containsOnlyKeys("ALBUMARTIST", "TRACKARTIST");
    }

    /** Perl: only when the compilation flag is set the artist stays the artist */
    @Test
    void onACompilation_theArtistStaysTheArtist() {
        assertThat(merge(tags("ARTIST", "Sting", "ALBUMARTIST", "Various Artists"), true)).containsExactly(
                Map.entry("ALBUMARTIST", List.of("Various Artists (VARIOUS ARTISTS, null)")),
                Map.entry("ARTIST", List.of("Sting (STING, null)")));
    }

    /** Bug 15553: without an artist or an album artist the track has "No Artist", the other roles stay */
    @Test
    void withoutArtistOrAlbumArtist_noArtist() {
        assertThat(merge(tags("COMPOSER", "Bach", "BAND", "Berliner"), null)).containsExactly(
                Map.entry("BAND", List.of("Berliner (BERLINER, null)")),
                Map.entry("COMPOSER", List.of("Bach (BACH, null)")),
                Map.entry("ARTIST", List.of("No Artist (NO ARTIST, null)")));
    }

    /**
     * Perl: Contributor add — one value is split at the split list, its sort names and MusicBrainz ids the same way and
     * by position; several values (a Vorbis comment) are names as they are
     */
    @Test
    void oneValueIsSplit_severalAreNames_sortNamesAndIdsByPosition() {
        assertThat(merge(tags("ARTIST", "Simon; Garfunkel", "ARTISTSORT", "Simon Paul; Garfunkel Art",
                "MUSICBRAINZ_ARTIST_ID", "id-1;id-2"), null)).containsExactly(
                Map.entry("ARTIST", List.of("Simon (SIMON PAUL, id-1)", "Garfunkel (GARFUNKEL ART, id-2)")));

        assertThat(merge(tags("ARTIST", "A; B", "ARTIST", " C "), null)).containsExactly(
                Map.entry("ARTIST", List.of("A; B (A B, null)", "C (C, null)")));
    }
}
