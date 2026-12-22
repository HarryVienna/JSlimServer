package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.favorites.PlayerPresets;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * jivefavorites set_preset (Perl: Jive.pm jiveFavoritesCommand): the parameters name what becomes the preset; the core
 * saves it (core.screen.Presets)
 */
class FavoritesRequestsPresetTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");
    private static final String LOGO = "http://swr3/logo.png";

    private final Players players = new Players();
    private final PlayerPresets presets = mock(PlayerPresets.class);
    private final Playback playback = mock(Playback.class);
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private Player player;
    private FavoritesRequests requests;

    @BeforeEach
    void setUp() {
        player = players.connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        mailboxes.of(ID).run(() -> player.playback(playback));
        when(presets.store(any(), anyInt(), any())).thenAnswer(inv -> inv.getArgument(2));
        requests = new FavoritesRequests(null, null, null, TestTexts.TRANSLATIONS, null, presets);
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    /** the command as the RequestManager runs it: in the player's mailbox */
    private Request jivefavorites(Object... params) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put(params[i].toString(), params[i + 1]);
        Request request = new Request(player, Operation.of("jivefavorites", false), map);
        mailboxes.of(ID).run(() -> requests.jiveFavoritesCommand(request));
        return request;
    }

    private Request setPreset(Object... params) {
        Object[] all = new Object[params.length + 2];
        all[0] = "_cmd";
        all[1] = "set_preset";
        System.arraycopy(params, 0, all, 2, params.length);
        return jivefavorites(all);
    }

    /** Perl: jivefavorites delete — asks back: Cancel, or Delete with the title, which runs favorites delete */
    @Test
    @SuppressWarnings("unchecked")
    void delete_asksBack() {
        Request request = jivefavorites("_cmd", "delete", "title", "SWR3", "url", "http://swr3/stream",
                "item_id", "4");

        List<Map<String, Object>> menu = (List<Map<String, Object>>) request.getResult("item_loop");
        assertThat(menu).extracting(item -> item.get("text")).containsExactly("Cancel", "Delete SWR3");
        Map<String, Object> go = (Map<String, Object>) ((Map<String, Object>) menu.get(1).get("actions")).get("go");
        assertThat(go.get("cmd")).isEqualTo(List.of("favorites", "delete"));
        assertThat((Map<String, Object>) go.get("params")).containsEntry("item_id", "4").containsEntry("title", "SWR3");
    }

    /** Unlike Perl (it built the menu of the command "undef"): without a command the request is wrong */
    @Test
    void withoutCommand_badParams() {
        assertThat(jivefavorites("title", "SWR3").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void theEntryWithItsIconBecomesThePreset() {
        Request request = setPreset("key", "3", "favorites_url", "http://swr3/stream", "favorites_title", "SWR3",
                "favorites_type", "audio", "icon", LOGO);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        verify(presets).store(ID, 3, new Playable("http://swr3/stream", "SWR3", UrlKind.AUDIO, Optional.empty(),
                Optional.of(LOGO)));
    }

    /** Perl: key 0 is preset 10; favorites_type playlist saves a playlist */
    @Test
    void keyZeroIsTheTenth_aPlaylistStaysOne() {
        setPreset("key", "0", "favorites_url", "file:///mix.m3u", "favorites_title", "Mix", "favorites_type",
                "playlist");

        verify(presets).store(ID, 10, new Playable("file:///mix.m3u", "Mix", UrlKind.PLAYLIST, Optional.empty(),
                Optional.empty()));
    }

    @Test
    void thePlayingStreamIsSavedWithThePictureItCameWith() {
        when(playback.playable(1)).thenReturn(Optional.of(
                Playable.audio("http://swr3/stream", "SWR3", Optional.of(LOGO))));

        setPreset("key", "2", "playlist_index", "1");

        verify(presets).store(ID, 2, new Playable("http://swr3/stream", "SWR3", UrlKind.AUDIO, Optional.empty(),
                Optional.of(LOGO)));
    }

    @Test
    void withoutUrlOrTitleNothingIsSaved() {
        Request request = setPreset("key", "2", "favorites_url", "http://swr3/stream");

        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_DISPATCH);
        verify(presets, never()).store(any(), anyInt(), any());
    }
}
