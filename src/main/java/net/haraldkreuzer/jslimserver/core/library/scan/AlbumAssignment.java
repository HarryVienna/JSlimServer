package net.haraldkreuzer.jslimserver.core.library.scan;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.SortText;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumTags;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Which album a file or a cue sheet belongs to (Perl: Slim::Schema _createOrUpdateAlbum): the one of the same title
 * that has a track in the same folder, unless their tags say they are of different albums; else, by its disc, disc count
 * or MusicBrainz ID, one of the same title and artist in another folder; else a new one. What the album is beyond its
 * title comes from its tracks (AlbumSummary).
 * <p>
 * Unlike Perl, which looks in the folder only for the track it read before and then compares the disc alone: there the
 * order of the files decides whether a track starts a second album of the same title, or joins one of another artist.
 */
@Component
public class AlbumAssignment {

    private static final Logger LOGGER = LoggerFactory.getLogger(AlbumAssignment.class);

    /**
     * What the album is found by
     *
     * @param title       ALBUM, null or blank for none (the album "No Album")
     * @param disc        DISC, null without
     * @param tags        what else the file says about its album
     * @param albumArtist the first ALBUMARTIST, null without
     * @param artist      the artist of the track
     * @param trackUrl    the URL of the track, of a cue sheet that of its first one
     * @param tracknum    the track number, null without
     */
    public record Input(String title, Integer disc, AlbumTags tags, Contributor albumArtist, Contributor artist,
                        String trackUrl, Integer tracknum) {

        /** It says something about discs, or has the ID of its album; without, an album is in one folder */
        boolean numbered() {
            return disc != null || tags.discs() != null || tags.musicbrainzId() != null;
        }
    }

    @PersistenceContext
    private EntityManager em;

    private final AlbumRepository albums;
    private final AlbumSummary albumSummary;
    private final LibraryEntries entries;
    private final SettingsStore settings;
    private final SortText sortText;

    public AlbumAssignment(AlbumRepository albums, AlbumSummary albumSummary, LibraryEntries entries,
                           SettingsStore settings, SortText sortText) {
        this.albums = albums;
        this.albumSummary = albumSummary;
        this.entries = entries;
        this.settings = settings;
        this.sortText = sortText;
    }

    /**
     * The album for the track
     *
     * @param current the album of a changed track, null for a new one; it is kept if the track is the only one in it
     */
    public Album assign(Input in, Album current, ScanRun run) {
        // Unlike Perl, where a changed track without a title of its album stays in the one it had
        if (in.title() == null || in.title().isBlank()) return noAlbum(run);
        String title = in.title().strip();
        boolean groupDiscs = settings.get(LibrarySettings.AREA).library().groupDiscs();
        Contributor contributor = contributor(in, run);
        return inFolder(title, in, groupDiscs)
                .or(() -> in.numbered() ? elsewhere(title, in, contributor, groupDiscs, run) : Optional.empty())
                .or(() -> Optional.ofNullable(current).filter(album -> onlyTrack(album, in.trackUrl()))
                        .map(album -> titled(album, title)))
                .orElseGet(() -> newAlbum(title, contributor));
    }

    /** Whose the album is as far as this track knows (AlbumSummary decides it by all its tracks) */
    private Contributor contributor(Input in, ScanRun run) {
        if (in.albumArtist() != null) return in.albumArtist();
        boolean compilation = Boolean.TRUE.equals(in.tags().compilation());
        return compilation ? entries.contributor(run.variousArtistsName()) : in.artist();
    }

    /**
     * The album of this title another track of the same folder is in. Their album artists, their MusicBrainz IDs and,
     * if discs are not grouped, their discs are the same, or one of them says none.
     */
    private Optional<Album> inFolder(String title, Input in, boolean groupDiscs) {
        String folder = dirname(in.trackUrl()) + "/";
        return em.createQuery("""
                SELECT a FROM Track t JOIN t.album a
                WHERE a.title = :title AND t.url <> :url AND t.url LIKE :folder ESCAPE '\\'
                  AND LOCATE('/', t.url, :rest) = 0
                  AND (:disc IS NULL OR t.disc IS NULL OR t.disc = :disc)
                  AND (:brainz IS NULL OR t.albumTags.musicbrainzId IS NULL OR t.albumTags.musicbrainzId = :brainz)
                  AND (:albumArtist IS NULL
                    OR NOT EXISTS (SELECT c.id FROM ContributorTrack c WHERE c.track = t AND c.role = :role)
                    OR EXISTS (SELECT c.id FROM ContributorTrack c
                               WHERE c.track = t AND c.role = :role AND c.contributor.id = :albumArtist))
                ORDER BY a.id""", Album.class)
                .setParameter("title", title).setParameter("url", in.trackUrl())
                .setParameter("folder", LibraryCleanup.like(folder) + "%").setParameter("rest", folder.length() + 1)
                .setParameter("disc", groupDiscs ? null : in.disc()).setParameter("brainz", in.tags().musicbrainzId())
                .setParameter("albumArtist", in.albumArtist() == null ? null : in.albumArtist().getId())
                .setParameter("role", ContributorRole.ALBUMARTIST.getId())
                .setMaxResults(1).getResultList().stream().findFirst();
    }

    /** The track is the only one of the album */
    private boolean onlyTrack(Album album, String url) {
        return em.createQuery("SELECT COUNT(t) FROM Track t WHERE t.album = :album AND t.url <> :url", Long.class)
                .setParameter("album", album).setParameter("url", url).getSingleResult() == 0;
    }

    /** The album of this title in another folder the tags fit (Perl: the SQL search of _createOrUpdateAlbum) */
    private Optional<Album> elsewhere(String title, Input in, Contributor contributor, boolean groupDiscs,
                                      ScanRun run) {
        albumSummary.updateTitled(title, run);
        // each disc, and each MusicBrainz ID, is an album of its own
        boolean ofOneDisc = !groupDiscs && (in.disc() != null || in.tags().musicbrainzId() != null);
        Optional<Album> found = em.createQuery(
                        "SELECT a FROM Album a WHERE a.title = :title ORDER BY a.id", Album.class)
                .setParameter("title", title).getResultList().stream()
                .filter(album -> fits(album, in, contributor, ofOneDisc)).findFirst();
        // a disc with a track of this number in another folder is another one (not for a compilation)
        if (found.isPresent() && ofOneDisc && in.tags().compilation() == null && hasNumberElsewhere(found.get(), in)) {
            LOGGER.info("Track number mismatch with album id {}", found.get().getId());
            return Optional.empty();
        }
        return found;
    }

    private static boolean fits(Album album, Input in, Contributor contributor, boolean ofOneDisc) {
        Integer disc = in.disc(), discs = in.tags().discs();
        String brainzId = in.tags().musicbrainzId();
        Boolean compilation = in.tags().compilation();

        if (brainzId != null && !brainzId.equals(album.getMusicbrainzId())) return false;
        if (compilation != null && !compilation.equals(album.getCompilation())) return false;
        // discs that are grouped have the ID to go by if that is all the tags say
        boolean byIdOnly = !ofOneDisc && disc == null && discs == null;
        if (!byIdOnly && !contributor.getId().equals(album.getContributor().getId())) return false;

        // no number fits only no number (bug 3662)
        if (disc == null && album.getDisc() != null) return false;
        if (disc == null && discs == null) return album.getDiscc() == null;
        if (ofOneDisc) return disc == null || disc.equals(album.getDisc());
        // grouped: the same count (bug 3254), or both have discs but no count (bug 3920)
        return discs != null ? discs.equals(album.getDiscc()) : album.getDisc() != null;
    }

    private boolean hasNumberElsewhere(Album album, Input in) {
        return in.tracknum() != null && em.createQuery(
                        "SELECT t.url FROM Track t WHERE t.album = :album AND t.tracknum = :number", String.class)
                .setParameter("album", album).setParameter("number", in.tracknum()).getResultList().stream()
                .anyMatch(url -> !dirname(url).equals(dirname(in.trackUrl())));
    }

    /** Perl: the singleton "No Album", of the "Various Artists" */
    private Album noAlbum(ScanRun run) {
        String title = entries.noAlbumTitle();
        return albums.findFirstByTitle(title)
                .orElseGet(() -> newAlbum(title, entries.contributor(run.variousArtistsName())));
    }

    private Album newAlbum(String title, Contributor contributor) {
        Album album = titled(new Album(), title);
        album.setContributor(contributor);
        return albums.save(album);
    }

    private Album titled(Album album, String title) {
        album.setTitle(title);
        album.setTitlesort(sortText.ignoreCaseArticles(title));
        album.setTitlesearch(SortText.ignoreCase(title, true));
        return album;
    }

    /** Perl: dirname($url) — the URL up to its last "/" */
    private static String dirname(String url) {
        int slash = url.lastIndexOf('/');
        return slash > 0 ? url.substring(0, slash) : url;
    }
}
