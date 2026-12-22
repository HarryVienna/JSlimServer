package net.haraldkreuzer.jslimserver.core.library.scan;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import net.haraldkreuzer.jslimserver.core.library.ArtworkCacheService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What a scan removes from the library (Perl: Slim::Utils::Scanner::Local deleted; the rescan subs of
 * Slim::Schema::Album, Contributor, Genre, Year; Slim::Schema wipeAllData). Native SQL where
 * the whole library changes, not single tracks.
 */
@Component
public class LibraryCleanup {

    private static final Logger LOGGER = LoggerFactory.getLogger(LibraryCleanup.class);

    /** A track of the library under a folder: its id and URL */
    public record Entry(long id, String url) {}

    @PersistenceContext
    private EntityManager em;

    private final ArtworkCacheService artworkCache;
    private final LibraryEntries entries;

    public LibraryCleanup(ArtworkCacheService artworkCache, LibraryEntries entries) {
        this.artworkCache = artworkCache;
        this.entries = entries;
    }

    /**
     * Perl: Local::rescan inDBOnlySQL — the files of the library under a folder URL ("file:///…/music/"): audio files,
     * cue sheets and the files they play (content types cue, cur); not the tracks a cue sheet makes (they go with their
     * sheet), not folders, not playlists of the playlist folder (that scan has its own)
     */
    @Transactional(readOnly = true)
    public List<Entry> files(String folderUrl) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT id, url FROM tracks
                WHERE url LIKE :prefix ESCAPE '\\'
                  AND (audio = TRUE OR content_type IN ('cue', 'cur'))
                  AND (cue_track IS NULL OR cue_track = FALSE)
                ORDER BY url""")
                .setParameter("prefix", like(folderUrl) + "%")
                .getResultList();
        return rows.stream().map(r -> new Entry(((Number) r[0]).longValue(), (String) r[1])).toList();
    }

    /**
     * The folders of the library under none of the folder URLs ("file:///…/music/", each ending in a slash) — those of
     * a music folder that was removed from the settings; the folders themselves stay. The number removed.
     */
    @Transactional
    public int deleteFoldersOutside(Collection<String> folderUrls) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("SELECT id, url FROM folders").getResultList();
        int deleted = 0;
        for (Object[] row : rows) {
            String url = (String) row[1];
            if (folderUrls.stream().anyMatch(prefix -> url.startsWith(prefix) || (url + "/").equals(prefix))) continue;
            em.createNativeQuery("DELETE FROM folders WHERE id = :id").setParameter("id", row[0]).executeUpdate();
            deleted++;
        }
        return deleted;
    }

    /**
     * The folders under a folder URL ("file:///…/music/") — and the folder itself — that are no directory any more.
     * Unlike Perl: Perl keeps its 'dir' tracks (inDBOnlySQL leaves them out); here a folder that is gone goes, its
     * folder_id with it.
     */
    @Transactional
    public int deleteGoneFolders(String folderUrl) {
        String self = folderUrl.endsWith("/") ? folderUrl.substring(0, folderUrl.length() - 1) : folderUrl;
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT id, url FROM folders WHERE url = :self OR url LIKE :prefix ESCAPE '\\'""")
                .setParameter("self", self)
                .setParameter("prefix", like(folderUrl) + "%")
                .getResultList();
        int deleted = 0;
        for (Object[] row : rows) {
            if (Files.isDirectory(FileUrls.pathFromFileURL((String) row[1]))) continue;
            em.createNativeQuery("DELETE FROM folders WHERE id = :id").setParameter("id", row[0]).executeUpdate();
            deleted++;
        }
        if (deleted > 0) LOGGER.info("Removed {} folders that are gone under {}", deleted, folderUrl);
        return deleted;
    }

    /** The file is a track of the library already (Perl: a changed file, not a new one) */
    @Transactional(readOnly = true)
    public boolean isTrack(String url) {
        return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM tracks WHERE url = :url")
                .setParameter("url", url).getSingleResult()).longValue() > 0;
    }

    /**
     * Perl: Local::deleted — a file that is gone: its track with the links to contributors, genres and comments; the
     * tracks made from it (a cue sheet's, or those of the file a sheet plays: url#start-end); what was known about the
     * file (scanned_files)
     */
    @Transactional
    public void deleteFile(Entry entry) {
        LOGGER.info("Handling deleted file {}", entry.url());
        // the tracks of a cue sheet (its playlist_track rows) and the tracks of the file a sheet plays
        @SuppressWarnings("unchecked")
        List<Number> made = em.createNativeQuery("""
                SELECT id FROM tracks WHERE url IN (SELECT track FROM playlist_track WHERE playlist = :id)
                   OR url LIKE :fragments ESCAPE '\\'""")
                .setParameter("id", entry.id())
                .setParameter("fragments", like(entry.url()) + "#%")
                .getResultList();
        @SuppressWarnings("unchecked")
        List<String> played = em.createNativeQuery("SELECT track FROM playlist_track WHERE playlist = :id")
                .setParameter("id", entry.id()).getResultList();
        for (Number id : made) deleteTrack(id.longValue());
        em.createNativeQuery("DELETE FROM playlist_track WHERE playlist = :id").setParameter("id", entry.id())
                .executeUpdate();
        releaseAudioFiles(audioFilesOf(played));
        deleteTrack(entry.id());
        em.createNativeQuery("DELETE FROM scanned_files WHERE url = :url").setParameter("url", entry.url())
                .executeUpdate();
    }

    /** The audio files the tracks of a cue sheet ("file#start-end") belong to */
    static Set<String> audioFilesOf(Collection<String> cueTracks) {
        Set<String> files = new LinkedHashSet<>();
        for (String track : cueTracks) {
            int fragment = track.lastIndexOf('#');
            if (fragment > 0) files.add(track.substring(0, fragment));
        }
        return files;
    }

    /** The tracks of these URLs, with their links to contributors, genres and comments */
    @Transactional
    public void deleteTracks(Collection<String> urls) {
        for (String url : urls) {
            @SuppressWarnings("unchecked")
            List<Number> ids = em.createNativeQuery("SELECT id FROM tracks WHERE url = :url")
                    .setParameter("url", url).getResultList();
            for (Number id : ids) deleteTrack(id.longValue());
        }
    }

    /**
     * Audio files a cue sheet played: those no sheet plays any more lose their row (cur) and what was known about
     * them (scanned_files), so they are read as tracks of their own again — also a file read as a track before a
     * sheet took it. Unlike Perl, which keeps the rows, and the files stay hidden (Local::new skips a file whose row
     * is cur).
     */
    @Transactional
    public void releaseAudioFiles(Collection<String> audioFiles) {
        for (String audioFile : audioFiles) {
            @SuppressWarnings("unchecked")
            List<Number> base = em.createNativeQuery("""
                    SELECT id FROM tracks WHERE url = :url AND content_type = 'cur'
                      AND NOT EXISTS (SELECT 1 FROM playlist_track WHERE track LIKE :fragments ESCAPE '\\')""")
                    .setParameter("url", audioFile)
                    .setParameter("fragments", like(audioFile) + "#%")
                    .getResultList();
            if (base.isEmpty()) continue;
            for (Number id : base) deleteTrack(id.longValue());
            em.createNativeQuery("DELETE FROM scanned_files WHERE url = :url").setParameter("url", audioFile)
                    .executeUpdate();
        }
    }

    /** The track with its links */
    private void deleteTrack(long id) {
        Track track = em.find(Track.class, id);
        if (track == null) return;
        track.setAlbum(null);
        for (String links : List.of("ContributorTrack", "Comment")) {
            em.createQuery("DELETE FROM " + links + " l WHERE l.track = :track").setParameter("track", track)
                    .executeUpdate();
        }
        em.remove(track);
        // its URL is free for a new one at once
        em.flush();
    }

    /**
     * Perl: Album/Contributor/Genre/Year rescan after a deleted or changed track — what no track has any more: albums
     * (with their contributor_album rows), works, genres, years, and contributors nothing refers to. Perl checks the
     * ones of the changed tracks; here the whole library, which also finds what was left before. The number removed.
     */
    @Transactional
    public int removeOrphans() {
        int removed = 0;
        removed += em.createNativeQuery("""
                DELETE FROM contributor_album WHERE album IN
                  (SELECT a.id FROM albums a WHERE NOT EXISTS (SELECT 1 FROM tracks t WHERE t.album = a.id))""")
                .executeUpdate();
        removed += em.createNativeQuery(
                "DELETE FROM albums a WHERE NOT EXISTS (SELECT 1 FROM tracks t WHERE t.album = a.id)").executeUpdate();
        removed += em.createNativeQuery(
                "DELETE FROM works w WHERE NOT EXISTS (SELECT 1 FROM tracks t WHERE t.work = w.id)").executeUpdate();
        removed += em.createNativeQuery(
                "DELETE FROM genres g WHERE NOT EXISTS (SELECT 1 FROM genre_track gt WHERE gt.genre = g.id)")
                .executeUpdate();
        // the years are those of tracks with an album (AlbumSummary)
        removed += em.createNativeQuery("""
                DELETE FROM years y WHERE NOT EXISTS (SELECT 1 FROM tracks t JOIN albums a ON a.id = t.album
                  WHERE t.release_year = y.id AND a.title <> :noAlbum)""")
                .setParameter("noAlbum", entries.noAlbumTitle()).executeUpdate();
        // Perl: "if no other tracks left, remove contributor" — and nothing else refers to it here
        removed += em.createNativeQuery("""
                DELETE FROM contributors c
                WHERE NOT EXISTS (SELECT 1 FROM contributor_track ct WHERE ct.contributor = c.id)
                  AND NOT EXISTS (SELECT 1 FROM contributor_album ca WHERE ca.contributor = c.id)
                  AND NOT EXISTS (SELECT 1 FROM tracks t WHERE t.primary_artist = c.id)
                  AND NOT EXISTS (SELECT 1 FROM albums a WHERE a.contributor = c.id)
                  AND NOT EXISTS (SELECT 1 FROM works w WHERE w.composer = c.id)""").executeUpdate();
        if (removed > 0) LOGGER.info("Removed {} entries without tracks", removed);
        return removed;
    }

    /**
     * Perl: Slim::Schema wipeAllData — the library emptied (order of the foreign keys) and the artwork cache.
     * track_added stays: no scan could tell its times again.
     */
    @Transactional
    public void wipe() {
        for (String table : List.of("folders", "scanned_files", "contributor_track", "contributor_album",
                "playlist_track", "genre_track", "comments", "tracks", "albums", "works", "genres", "years",
                "contributors")) {
            em.createNativeQuery("DELETE FROM " + table).executeUpdate();
        }
        artworkCache.wipe();
        LOGGER.info("Library wiped");
    }

    /** A LIKE pattern for a literal prefix: % _ and the escape character escaped */
    static String like(String literal) {
        return literal.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
