package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * The saved playlists as a list, sorted by title (Perl: Slim::Control::Queries playlistsQuery with
 * Slim::Schema::ResultSet::Playlist getPlaylists('all', $search)).
 */
@Service
public class PlaylistList {

    /**
     * A playlist of the list.
     *
     * @param textKey the letter it sorts under
     * @param remote  the playlist is a remote stream list
     */
    public record Playlist(long id, String title, String url, String textKey, boolean remote) {
    }

    private final TrackRepository tracks;
    private final SettingsStore settings;

    public PlaylistList(TrackRepository tracks, SettingsStore settings) {
        this.tracks = tracks;
        this.settings = settings;
    }

    /** @param search words of the title, null: all playlists ("" is a search that finds all) */
    @Transactional(readOnly = true)
    public ListPage<Playlist> page(String search, ListPage.Range range) {
        List<String> patterns = search != null
                ? SearchPatterns.of(search, settings.get(LibrarySettings.AREA).browse().searchSubstring()) : null;
        // 'all' = internal playlists ($Slim::Music::Info::suffixes{'playlist:'})
        List<Long> ids = tracks.getPlaylists(List.of("ssp"), patterns);
        int count = ids.size();

        List<Playlist> items = new ArrayList<>();
        if (range.valid(count)) {
            for (Long id : ids.subList(range.first(), range.last(count) + 1)) {
                Track playlist = tracks.findById(id).orElse(null);
                if (playlist == null) continue;
                items.add(new Playlist(playlist.getId(), playlist.getTitle(), playlist.getUrl(),
                        IndexBar.keyOf(playlist.getTitlesort()), Boolean.TRUE.equals(playlist.getRemote())));
            }
        }
        return new ListPage<>(items, count);
    }
}
