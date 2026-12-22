package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.LibraryNames;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.randommix.MixType;
import net.haraldkreuzer.jslimserver.core.randommix.RandomMix;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.mockito.Mockito.*;

/** The LMS commands of Random Mix (Perl: RandomPlay::Plugin cliRequest, cliIsActive, chooseGenre). */
class RandomMixRequestsTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:cc:cc:04");

    private final RandomMix mix = mock(RandomMix.class);
    private final LibraryNames names = mock(LibraryNames.class);
    private final RandomMixRequests requests = new RandomMixRequests(mix, names);

    private Request request(Map<String, Object> params) {
        Request request = mock(Request.class);
        when(request.getPlayerId()).thenReturn(ID);
        params.forEach((key, value) -> when(request.getParam(key)).thenReturn(String.valueOf(value)));
        return request;
    }

    @Test
    void thePluralsAndArtistsAreTheKinds() {
        // Perl: %mixTypeMap
        requests.randomplay(request(Map.of("_mode", "tracks")));
        requests.randomplay(request(Map.of("_mode", "artists")));
        requests.randomplay(request(Map.of("_mode", "albums")));
        requests.randomplay(request(Map.of("_mode", "year")));
        verify(mix).start(ID, MixType.TRACK, null, null);
        verify(mix).start(ID, MixType.CONTRIBUTOR, null, null);
        verify(mix).start(ID, MixType.ALBUM, null, null);
        verify(mix).start(ID, MixType.YEAR, null, null);
    }

    @Test
    void anUnknownModeIsABadRequestAndDisableStops() {
        Request bad = request(Map.of("_mode", "genres"));
        requests.randomplay(bad);
        verify(bad).setStatus(RequestStatus.BAD_PARAMS);

        requests.randomplay(request(Map.of("_mode", "disable")));
        verify(mix).stop(ID);
    }

    @Test
    void theGenresOfTheCall() {
        // Perl: genres: (uri-escaped, comma separated), genre_id:
        requests.randomplay(request(Map.of("_mode", "tracks", "genres", "Rock%2CPop")));
        verify(mix).start(ID, MixType.TRACK, Set.of("Rock", "Pop"), null);
        // Perl: uri_unescape leaves '+' as it is
        requests.randomplay(request(Map.of("_mode", "tracks", "genres", "R+B")));
        verify(mix).start(ID, MixType.TRACK, Set.of("R+B"), null);

        when(names.genres(List.of(7L))).thenReturn(List.of("Jazz"));
        requests.randomplay(request(Map.of("_mode", "albums", "genre_id", "7")));
        verify(mix).start(ID, MixType.ALBUM, Set.of("Jazz"), null);

        // an unknown genre: the genres of the setting
        when(names.genres(List.of(8L))).thenReturn(List.of());
        requests.randomplay(request(Map.of("_mode", "year", "genre_id", "8")));
        verify(mix).start(ID, MixType.YEAR, null, null);
    }

    @Test
    void isActiveNamesTheKind() {
        when(mix.active(ID)).thenReturn(Optional.of(MixType.ALBUM));
        Request request = request(Map.of());
        requests.isActive(request);
        verify(request).addResult("_randomplayisactive", "album");
    }

    @Test
    void choosingGenresGoesToTheCore() {
        requests.chooseGenre(request(Map.of("_genre", "Rock", "_value", "0")));
        requests.chooseAllGenres(request(Map.of("_value", "1")));
        verify(mix).chooseGenre("Rock", false);
        verify(mix).chooseAllGenres(true);
    }
}
