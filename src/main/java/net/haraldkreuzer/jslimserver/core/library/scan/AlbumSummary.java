package net.haraldkreuzer.jslimserver.core.library.scan;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.SortText;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumTags;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorAlbum;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorAlbumRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * What an album is, made from all its tracks: its artist, whether it is a compilation, year, discs, gain, cover and its
 * contributors. It depends on the tracks the album has, not on the order they were scanned in or on what was scanned
 * before. An album one of whose tracks comes, changes or goes is outdated (Album.outdated, in the database, so a scan
 * that was cut off leaves no wrong album); it is made anew when the scan looks for an album of its title, every few
 * seconds while the scan runs, and at its end, not for every track. Where the tracks disagree, the last one that says
 * something counts, in the order of their URLs (Perl: _createOrUpdateAlbum sets the values of each track it reads, so
 * the last one stays).
 */
@Component
public class AlbumSummary {

    /** What a track gives its album */
    record TrackValues(Integer disc, Integer year, String coverid, AlbumTags tags, Contributor artist) {

        TrackValues {
            if (tags == null) tags = AlbumTags.NONE;
        }
    }

    /** A contributor of the album in a role */
    private record Credit(int role, long contributor) {
    }

    @PersistenceContext
    private EntityManager em;

    private final AlbumRepository albums;
    private final AlbumCovers covers;
    private final ContributorAlbumRepository contributorAlbums;
    private final LibraryEntries entries;
    private final SettingsStore settings;
    private final SortText sortText;

    public AlbumSummary(AlbumRepository albums, AlbumCovers covers, ContributorAlbumRepository contributorAlbums,
                        LibraryEntries entries, SettingsStore settings, SortText sortText) {
        this.albums = albums;
        this.covers = covers;
        this.contributorAlbums = contributorAlbums;
        this.entries = entries;
        this.settings = settings;
        this.sortText = sortText;
    }

    /** The outdated albums */
    @Transactional(readOnly = true)
    public List<Long> outdated() {
        return em.createQuery("SELECT a.id FROM Album a WHERE a.outdated ORDER BY a.id", Long.class).getResultList();
    }

    /** The outdated albums of this title made anew, before one of them is looked for by its values */
    void updateTitled(String title, ScanRun run) {
        for (long album : em.createQuery("SELECT a.id FROM Album a WHERE a.outdated AND a.title = :title", Long.class)
                .setParameter("title", title).getResultList()) update(album, run);
    }

    /**
     * The album as its tracks make it; one that has none is left as it is (LibraryCleanup removes it)
     *
     * @param run the scan: its contributor of the compilations and the images it found
     */
    @Transactional
    public void update(long albumId, ScanRun run) {
        em.flush();
        Album album = albums.findById(albumId).orElse(null);
        if (album == null) return;
        covers.update(albumId, run);
        if (album.getTitle().equals(entries.noAlbumTitle())) {
            // Perl: the singleton "No Album" has nothing of its tracks but whether their artists differ (bug 17370)
            album.setContributor(entries.contributor(run.variousArtistsName()));
            album.setCompilation(artistsDiffer(albumId));
            album.setYear(0);
        } else {
            List<TrackValues> tracks = tracks(albumId);
            if (tracks.isEmpty()) return;
            fromTracks(album, tracks, run);
            // Perl: "don't add years for tracks without albums" (bug 3911)
            tracks.stream().map(TrackValues::year).filter(Objects::nonNull).distinct().forEach(entries::year);
        }
        album.setOutdated(false);
        albums.save(album);
        contributors(album);
    }

    private void fromTracks(Album album, List<TrackValues> tracks, ScanRun run) {
        // Always normalize the sort, as ALBUMSORT could come from a TSOA tag
        album.setTitlesort(sortText.ignoreCaseArticles(last(tracks, t -> t.tags().sort()).orElse(album.getTitle())));
        album.setMusicbrainzId(last(tracks, t -> t.tags().musicbrainzId()).orElse(null));
        album.setReplayGain(last(tracks, t -> t.tags().replayGain()).orElse(null));
        album.setReplayPeak(last(tracks, t -> t.tags().replayPeak()).orElse(null));
        // Perl: Bug 3759 — 0 is the year of none
        album.setYear(last(tracks, t -> t.year() == null || t.year() == 0 ? null : t.year()).orElse(0));
        album.setDisc(last(tracks, TrackValues::disc).orElse(null));
        album.setDiscc(discs(tracks));
        album.setArtwork(last(tracks, TrackValues::coverid).orElse(null));
        artist(album, tracks, run);
    }

    /** Perl: "Make sure we have a good value for DISCC if grouping or if one is supplied" — the highest number */
    private Integer discs(List<TrackValues> tracks) {
        if (!settings.get(LibrarySettings.AREA).library().groupDiscs()
                && last(tracks, t -> t.tags().discs()).isEmpty()) return null;
        int highest = 0;
        for (TrackValues track : tracks) {
            if (track.disc() != null) highest = Math.max(highest, track.disc());
            if (track.tags().discs() != null) highest = Math.max(highest, track.tags().discs());
        }
        return highest == 0 ? null : highest;
    }

    /**
     * Perl: _createOrUpdateAlbum, mergeSingleVAAlbum — the album belongs to its album artist. Without one a compilation
     * belongs to the "Various Artists": one that is tagged so, or, where no track says, one whose tracks have different
     * artists. Any other belongs to the artist of its tracks. An album artist "Various Artists" makes it one, too.
     */
    private void artist(Album album, List<TrackValues> tracks, ScanRun run) {
        Optional<Boolean> tagged = last(tracks, t -> t.tags().compilation());
        Optional<Contributor> albumArtist = albumArtist(album.getId());
        boolean compilation = tagged.orElseGet(() -> albumArtist.isEmpty() && artistsDiffer(album.getId()))
                || albumArtist.filter(a -> a.getName().equalsIgnoreCase(run.variousArtistsName())).isPresent();
        album.setCompilation(compilation);
        album.setContributor(albumArtist.orElseGet(() -> compilation ? entries.contributor(run.variousArtistsName())
                : last(tracks, TrackValues::artist).orElse(null)));
    }

    private static <T> Optional<T> last(List<TrackValues> tracks, Function<TrackValues, T> value) {
        return tracks.reversed().stream().map(value).filter(Objects::nonNull).findFirst();
    }

    private List<TrackValues> tracks(long albumId) {
        return em.createQuery("""
                SELECT t.disc, t.year, t.coverid, t.albumTags, a FROM Track t LEFT JOIN t.primaryArtist a
                WHERE t.album.id = :album ORDER BY t.url""", TrackValues.class)
                .setParameter("album", albumId).getResultList();
    }

    /** The first ALBUMARTIST of the last track that has one */
    private Optional<Contributor> albumArtist(long albumId) {
        return em.createQuery("""
                SELECT c FROM ContributorTrack ct JOIN ct.contributor c JOIN ct.track t
                WHERE t.album.id = :album AND ct.role = :role ORDER BY t.url DESC, ct.id""", Contributor.class)
                .setParameter("album", albumId).setParameter("role", ContributorRole.ALBUMARTIST.getId())
                .setMaxResults(1).getResultList().stream().findFirst();
    }

    /** Perl: mergeSingleVAAlbum — not all tracks have the same ARTIST contributors */
    private boolean artistsDiffer(long albumId) {
        return ((Number) em.createNativeQuery("""
                SELECT COUNT(DISTINCT artists) FROM (
                  SELECT LISTAGG(ct.contributor, ',') WITHIN GROUP (ORDER BY ct.contributor) AS artists
                  FROM contributor_track ct JOIN tracks t ON t.id = ct.track
                  WHERE t.album = :album AND ct.role = :role GROUP BY ct.track) a""")
                .setParameter("album", albumId).setParameter("role", ContributorRole.ARTIST.getId())
                .getSingleResult()).longValue() > 1;
    }

    /**
     * The contributors of the album: those of its tracks, each role once. Their order is that of the last track that has
     * them (Perl: REPLACE INTO contributor_album for each track); clients see it as the order of the album's artists.
     */
    private void contributors(Album album) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT role, contributor FROM (
                  SELECT ct.role, ct.contributor, t.url, ct.id,
                    ROW_NUMBER() OVER (PARTITION BY ct.role, ct.contributor ORDER BY t.url DESC, ct.id DESC) AS n
                  FROM contributor_track ct JOIN tracks t ON t.id = ct.track WHERE t.album = :album) c
                WHERE n = 1 ORDER BY url, id""").setParameter("album", album.getId()).getResultList();
        List<Credit> credits = rows.stream()
                .map(r -> new Credit(((Number) r[0]).intValue(), ((Number) r[1]).longValue())).toList();
        List<ContributorAlbum> stored = contributorAlbums.findByAlbumOrderById(album);
        int same = 0;
        while (same < stored.size() && same < credits.size() && credits.get(same).equals(new Credit(
                stored.get(same).getRole(), stored.get(same).getContributor().getId()))) same++;
        contributorAlbums.deleteAllInBatch(stored.subList(same, stored.size()));
        for (Credit credit : credits.subList(same, credits.size())) {
            ContributorAlbum row = new ContributorAlbum();
            row.setRole(credit.role());
            row.setContributor(em.getReference(Contributor.class, credit.contributor()));
            row.setAlbum(album);
            contributorAlbums.save(row);
        }
    }
}
