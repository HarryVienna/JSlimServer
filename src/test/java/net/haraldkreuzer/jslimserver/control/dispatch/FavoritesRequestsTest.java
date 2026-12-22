package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.favorites.Favorite;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritePath;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritesMenu;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The favorites commands on the core's favorites (Perl: Slim::Plugin::Favorites::Plugin cliDelete) */
class FavoritesRequestsTest {

    private final Favorites favorites = mock(Favorites.class);
    private final FavoritesMenu favoritesMenu = mock(FavoritesMenu.class);
    private final Translations translations = mock(Translations.class);
    private final TrackService trackService = mock(TrackService.class);
    private final FavoritesRequests requests = new FavoritesRequests(favorites, favoritesMenu, trackService, translations,
            null, null);

    private static Request request(String sub, Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        return new Request(null, Operation.of("favorites", sub, false), map);
    }

    /**
     * A folder deleted by its index alone (the WebUI, a folder has no URL): it is deleted and the request is done —
     * the popup once failed on the missing name (List.of with null), the client got no answer
     */
    @Test
    void deleteByIndexAlone_isDone() {
        FavoritePath path = FavoritePath.parse("2").orElseThrow();
        when(favorites.at(path)).thenReturn(Optional.of(Favorite.folder("Klassik").withItems(List.of())));
        when(favorites.delete(path)).thenReturn(true);
        when(translations.text(eq("FAVORITES_DELETING"), any(Object[].class))).thenReturn("Deleting from favorites");

        Request request = request("delete", "item_id", "2");
        requests.delete(request);

        verify(favorites).delete(path);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
    }

    /** Perl: cliExists — a track id stands for the url of the track */
    @Test
    void existsOfATrackId_theFavoriteOfItsUrl() {
        Track track = new Track();
        track.setUrl("file:///music/teardrop.flac");
        when(trackService.find(7)).thenReturn(track);
        when(favorites.find("file:///music/teardrop.flac")).thenReturn(FavoritePath.parse("1.2"));

        Request request = request("exists", "_id", "7");
        requests.exists(request);

        assertThat(request.getResults()).containsEntry("exists", 1).containsEntry("index", "1.2");
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
    }

    @Test
    void existsOfAnUnknownTrackId_isBadParams() {
        Request request = request("exists", "_id", "8");
        requests.exists(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void existsOfAUrlThatIsNoFavorite() {
        when(favorites.find("http://gm.example/fm4.mp3")).thenReturn(Optional.empty());

        Request request = request("exists", "_id", "http://gm.example/fm4.mp3");
        requests.exists(request);

        assertThat(request.getResults()).containsEntry("exists", 0).doesNotContainKey("index");
    }

    @Test
    void deleteWithoutIndexOrUrl_isBadParams() {
        Request request = request("delete");
        requests.delete(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void addAndDeleteReportStoredTitleWhenFavoritesResolvesBookmark() {
        String sessionUrl = "spotifyconnect://00:04:20:12:34:56";
        String playlistUrl = "spotify:playlist:37i9dQZEVXcUELAUJj45OP";
        FavoritePath path = FavoritePath.parse("0").orElseThrow();
        Favorite stored = Favorite.entry("Discover Weekly", playlistUrl, UrlKind.AUDIO,
                Optional.of("https://i.scdn.co/cover"), Optional.empty());
        when(favorites.insert(eq(FavoritePath.TOP), any())).thenReturn(Optional.of(path));
        when(favorites.at(path)).thenReturn(Optional.of(stored));
        when(translations.text(any())).thenReturn("ok");

        Request add = request("add", "url", sessionUrl, "title", "Current Song", "type", "audio");
        requests.add(add);
        assertThat(add.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(add.getResults()).containsEntry("title", "Discover Weekly");

        when(favorites.find(sessionUrl)).thenReturn(Optional.of(path));
        when(favorites.deleteUrl(sessionUrl)).thenReturn(true);
        Request delete = request("delete", "url", sessionUrl);
        requests.delete(delete);
        verify(favorites).deleteUrl(sessionUrl);
        assertThat(delete.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(delete.getResults()).containsEntry("title", "Discover Weekly");
    }
}
