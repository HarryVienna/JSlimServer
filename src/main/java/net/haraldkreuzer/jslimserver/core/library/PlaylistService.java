package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;

import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.library.entity.PlaylistTrack;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.PlaylistTrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Perl: Slim::Schema::Playlist (tracks, setTracks, _addTracksToPlaylist) and
 * Slim::Schema::ResultSet::PlaylistTrack getTracks — a playlist is a row of the tracks table, its entries
 * are playlist_track rows with the URL of the track.
 */
@Service
public class PlaylistService {

    private static final Logger log = LoggerFactory.getLogger(PlaylistService.class);

    private final PlaylistTrackRepository playlistTrackRepository;
    private final TrackRepository trackRepository;
    private final TrackService trackService;

    public PlaylistService(PlaylistTrackRepository playlistTrackRepository, TrackRepository trackRepository,
                           TrackService trackService) {
        this.playlistTrackRepository = playlistTrackRepository;
        this.trackRepository = trackRepository;
        this.trackService = trackService;
    }

    /**
     * Perl: Slim::Schema->find('Playlist', $id) — any row of the tracks table (the Playlist result source
     * has no condition on the content type).
     */
    @Transactional(readOnly = true)
    public Optional<Track> find(long id) {
        return trackRepository.findById(id);
    }

    /** The saved playlist of this title, the first one if there are more (Perl: playlistcontrolCommand playlist_name) */
    @Transactional(readOnly = true)
    public Optional<Track> byTitle(String title) {
        return trackRepository.findFirstByTitleOrderByIdAsc(title);
    }

    /** All saved playlists ({@code ssp}), in library order */
    @Transactional(readOnly = true)
    public List<Track> savedPlaylists() {
        List<Long> ids = trackRepository.getPlaylists(List.of("ssp"), null);
        if (ids.isEmpty()) return List.of();
        Map<Long, Track> byId = new HashMap<>();
        trackRepository.findAllById(ids).forEach(t -> byId.put(t.getId(), t));
        List<Track> result = new ArrayList<>(ids.size());
        for (Long id : ids) {
            Track t = byId.get(id);
            if (t != null) result.add(t);
        }
        return result;
    }

    /** Number of entries stored in this playlist */
    @Transactional(readOnly = true)
    public int trackCount(long playlistId) {
        return playlistTrackRepository.findByPlaylistIdOrderByPositionAscIdAsc(playlistId).size();
    }

    /**
     * Perl: Slim::Schema::Playlist tracks($library_id) — the entries in position order; PlaylistTrack
     * inflate_result gives Slim::Schema->objectForUrl({url, create => 1, readTags => 1, playlistId}).
     */
    @Transactional
    public List<LibraryItem> tracks(Track playlist) {
        List<LibraryItem> tracks = new ArrayList<>();
        for (PlaylistTrack pt : playlistTrackRepository.findByPlaylistIdOrderByPositionAscIdAsc(playlist.getId())) {
            // Perl: a folder in a playlist file is a 'dir' track of the playlist
            LibraryItem track = trackService.findOrCreateItem(pt.getTrack());
            // Perl: inflate_result returns undef for a URL it cannot create — DBIC keeps it in the list
            // Unlike Perl: Java skips entries without an object (no caller can use them)
            if (track != null) tracks.add(track);
        }
        return tracks;
    }

    /** Perl: Slim::Schema::Playlist setTracks($tracks) — replace the entries; null entries are left out */
    @Transactional
    public void setTracks(Track playlist, List<? extends LibraryItem> tracks) {
        // Remove the old tracks associated with this playlist.
        playlistTrackRepository.deleteByPlaylistId(playlist.getId());
        addTracksToPlaylist(playlist, tracks, 0);
    }

    /** Perl: Slim::Schema::Playlist _addTracksToPlaylist($tracks, $position) */
    private void addTracksToPlaylist(Track playlist, List<? extends LibraryItem> tracks, int position) {
        if (tracks == null) {
            tracks = List.of();
        }

        for (LibraryItem track : tracks) {
            String url = track != null ? track.url() : null;
            if (url != null) {
                PlaylistTrack pt = new PlaylistTrack();
                pt.setPlaylist(playlist);
                pt.setTrack(url);
                pt.setPosition(position++);
                playlistTrackRepository.save(pt);
            }
        }
    }

    /** Perl: Slim::Schema::Track isPlaylist — Slim::Music::Info::isPlaylist($self->url) */
    public static boolean isPlaylist(Track track) {
        return track != null && ContentTypes.isPlaylist(track.getContent_type()) != null;
    }
}
