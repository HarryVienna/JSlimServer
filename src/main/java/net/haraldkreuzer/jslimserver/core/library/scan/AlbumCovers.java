package net.haraldkreuzer.jslimserver.core.library.scan;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The covers of the tracks of an album (Perl: Slim::Music::Artwork updateStandaloneArtwork, precacheAllArtwork): the
 * picture in the file of a track, else the image of its folder. With the setting precacheArtwork the tracks with the
 * same cover share one id, that of the first of them, so clients load the picture once. They are found when the album
 * is made from its tracks (AlbumSummary); an image that comes, changes or goes in a folder changes no audio file, so a
 * scan also looks for the albums that have another cover now.
 * Unlike Perl: the resized images are made when a client asks for them (ArtworkController).
 */
@Component
public class AlbumCovers {

    /** So many rows are updated with one statement */
    private static final int CHUNK = 500;

    private static final String TRACKS = """
            SELECT t.id, t.url, t.album.id, t.cover, t.coverid, t.timestamp, t.filesize FROM Track t
            WHERE t.url LIKE 'file:%' AND\s""";

    /** A track with the cover it has */
    record TrackCover(long id, String url, long album, String cover, String coverid, Long timestamp, Long filesize) {
    }

    /** What a track keeps of its cover; both null without one */
    private record Value(String cover, String id) {
    }

    private record CoverOfAlbum(long album, String cover) {
    }

    @PersistenceContext
    private EntityManager em;

    private final SettingsStore settings;

    public AlbumCovers(SettingsStore settings) {
        this.settings = settings;
    }

    /** The tracks of the album get the covers they have now */
    @Transactional
    public void update(long album, ScanRun run) {
        changed(query("t.album.id = :album ORDER BY t.id").setParameter("album", album), run)
                .forEach((value, tracks) -> {
                    for (List<Long> chunk : chunks(tracks.stream().map(TrackCover::id).toList())) {
                        em.createQuery("""
                                UPDATE Track t SET t.cover = :cover, t.coverid = :coverid WHERE t.id IN :tracks""")
                                .setParameter("cover", value.cover()).setParameter("coverid", value.id())
                                .setParameter("tracks", chunk).executeUpdate();
                    }
                });
    }

    /**
     * The albums with a track that has another cover now are outdated; not counted are those that are it already, they
     * get their covers when they are made
     *
     * @param folderUrl the albums with a track under this folder ("file:///…/music/")
     * @return their number
     */
    @Transactional
    public int outdate(String folderUrl, ScanRun run) {
        List<Long> albums = changed(query("""
                t.album.outdated = FALSE
                  AND t.album.id IN (SELECT u.album.id FROM Track u WHERE u.url LIKE :folder ESCAPE '\\')
                ORDER BY t.id""").setParameter("folder", LibraryCleanup.like(folderUrl) + "%"), run)
                .values().stream().flatMap(List::stream).map(TrackCover::album).distinct().toList();
        for (List<Long> chunk : chunks(albums)) {
            em.createQuery("UPDATE Album a SET a.outdated = TRUE WHERE a.id IN :albums")
                    .setParameter("albums", chunk).executeUpdate();
        }
        return albums.size();
    }

    /** The tracks, the first ones first, by the cover they have now, if it is another one */
    private Map<Value, List<TrackCover>> changed(TypedQuery<TrackCover> tracks, ScanRun run) {
        boolean shared = settings.get(LibrarySettings.AREA).library().precacheArtwork();
        Map<CoverOfAlbum, String> ids = new HashMap<>();
        Map<Value, List<TrackCover>> changed = new LinkedHashMap<>();
        for (TrackCover track : tracks.getResultList()) {
            Value value = value(track, run.images());
            if (shared && value.id() != null) {
                String first = ids.putIfAbsent(new CoverOfAlbum(track.album(), value.cover()), value.id());
                if (first != null) value = new Value(value.cover(), first);
            }
            if (!Objects.equals(value.cover(), track.cover()) || !Objects.equals(value.id(), track.coverid())) {
                changed.computeIfAbsent(value, v -> new ArrayList<>()).add(track);
            }
        }
        return changed;
    }

    private static Value value(TrackCover track, FolderImages images) {
        Cover cover;
        if (Cover.isEmbedded(track.cover())) {
            cover = new Cover(track.cover(), track.timestamp(), track.filesize());
        } else {
            Path folder = FileUrls.pathFromFileURL(track.url()).getParent();
            FolderImages.Folder found = images.of(folder);
            if (!found.readable()) return new Value(track.cover(), track.coverid());
            cover = found.image().orElse(null);
        }
        return cover == null ? new Value(null, null) : new Value(cover.value(), cover.id(track.url()));
    }

    private TypedQuery<TrackCover> query(String where) {
        return em.createQuery(TRACKS + where, TrackCover.class);
    }

    private static List<List<Long>> chunks(List<Long> ids) {
        List<List<Long>> chunks = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += CHUNK) {
            chunks.add(ids.subList(from, Math.min(from + CHUNK, ids.size())));
        }
        return chunks;
    }
}
