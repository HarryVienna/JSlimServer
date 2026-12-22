package net.haraldkreuzer.jslimserver.core.queue;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The order in which the tracks of a search are loaded (Perl: playlistXtracksCommand — the tracks of a search by title,
 * artist or genre are shuffled before they go into the queue): with the pref useBalancedShuffle balanced by artist, by
 * album for an artist search, else Fisher-Yates.
 */
@Component
public class SearchShuffle {

    /** What the balanced shuffle spreads apart */
    public enum By {
        /** Perl: $track->artistName */
        ARTIST,
        /** Perl: $track->albumname — for an artist search */
        ALBUM
    }

    private final SettingsStore settings;
    private final Random random = new Random();

    public SearchShuffle(SettingsStore settings) {
        this.settings = settings;
    }

    /** The library objects (Track, RemoteTrack) in a new order */
    public List<TrackItem> shuffled(List<? extends TrackItem> tracks, By by) {
        if (!settings.get(ServerSettings.AREA).queue().balancedShuffle()) {
            List<TrackItem> list = new ArrayList<>(tracks);
            Shuffles.fisherYates(list, random);
            return list;
        }

        Map<Integer, String> categories = new LinkedHashMap<>();
        for (int i = 0; i < tracks.size(); i++) {
            String category = null;
            if (tracks.get(i) instanceof Track track) {
                category = by == By.ALBUM
                        ? (track.getAlbum() != null ? track.getAlbum().getTitle() : null)
                        : (track.getPrimaryArtist() != null ? track.getPrimaryArtist().getName() : null);
            }
            categories.put(i, category != null ? category : "");
        }
        List<TrackItem> sorted = new ArrayList<>();
        for (int i : Shuffles.balanced(categories, random)) sorted.add(tracks.get(i));
        return sorted;
    }
}
