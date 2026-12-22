package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The browse settings that apply to a player: its own value, else the library's (Perl: $prefs->client($client)->get,
 * which falls back to the server pref).
 */
class PlayerBrowseTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");
    private static final Optional<PlayerId> PLAYER = Optional.of(ID);

    private final SettingsStore settings = mock(SettingsStore.class);
    private final PlayerSettingsService playerSettings = mock(PlayerSettingsService.class);
    private final PlayerQueries queries = mock(PlayerQueries.class);
    private final PlayerBrowse browse = new PlayerBrowse(settings, playerSettings, queries);

    private LibrarySettings library = LibrarySettings.DEFAULTS;
    private PlayerSettings own = PlayerSettings.defaults(DeviceProfile.CLIENT);

    PlayerBrowseTest() {
        when(settings.get(LibrarySettings.AREA)).thenAnswer(call -> library);
        when(playerSettings.get(PlayerSettings.AREA, ID)).thenAnswer(call -> own);
        when(queries.queue(ID)).thenReturn(Optional.of(new QueueView(2, 0, true, true)));
    }

    private void library(boolean playWholeAlbum, TouchToPlay touchToPlay) {
        library = library.withBrowse(library.browse().withPlayWholeAlbum(playWholeAlbum).withTouchToPlay(touchToPlay));
    }

    private void own(Optional<Boolean> playWholeAlbum, Optional<TouchToPlay> touchToPlay) {
        own = own.withBrowse(own.browse().withPlayWholeAlbum(playWholeAlbum).withTouchToPlay(touchToPlay));
    }

    @Test
    void playWholeAlbum_thePlayersOwnValue_elseTheLibrarys() {
        library(true, TouchToPlay.PROTECT_UNLESS_RADIO);
        assertThat(browse.playWholeAlbum(PLAYER)).isTrue();
        own(Optional.of(false), Optional.empty());
        assertThat(browse.playWholeAlbum(PLAYER)).isFalse();
    }

    @Test
    void playWholeAlbum_withoutPlayer_theLibrarys() {
        library(false, TouchToPlay.PROTECT_UNLESS_RADIO);
        own(Optional.of(true), Optional.empty());
        assertThat(browse.playWholeAlbum(Optional.empty())).isFalse();
    }

    @Test
    void touch_theLibrarysMode_unlessThePlayerHasItsOwn() {
        library(true, TouchToPlay.PROTECT);
        assertThat(browse.protectsQueueOnTouch(PLAYER, Optional.empty())).isTrue();
        own(Optional.empty(), Optional.of(TouchToPlay.REPLACE));
        assertThat(browse.protectsQueueOnTouch(PLAYER, Optional.empty())).isFalse();
    }

    /** Perl: $request->getParam('defeatDestructiveTouchToPlay') goes before both settings */
    @Test
    void touch_theModeAskedFor_goesFirst() {
        own(Optional.empty(), Optional.of(TouchToPlay.PROTECT));
        assertThat(browse.protectsQueueOnTouch(PLAYER, Optional.of(TouchToPlay.REPLACE))).isFalse();
    }

    /** the mode decides on the queue of the player as it is now */
    @Test
    void touch_decidesOnTheQueueOfThePlayer() {
        library(true, TouchToPlay.PROTECT_UNLESS_RADIO);
        assertThat(browse.protectsQueueOnTouch(PLAYER, Optional.empty())).isTrue();
        when(queries.queue(ID)).thenReturn(Optional.of(new QueueView(2, 0, true, false)));
        assertThat(browse.protectsQueueOnTouch(PLAYER, Optional.empty())).isFalse();
    }

    /** a player without a queue (unknown, before its HELO) has an empty one */
    @Test
    void touch_aPlayerWithoutQueue_hasAnEmptyOne() {
        when(queries.queue(ID)).thenReturn(Optional.empty());
        library(true, TouchToPlay.PROTECT_UNLESS_RADIO);
        assertThat(browse.protectsQueueOnTouch(PLAYER, Optional.empty())).isFalse();
        library(true, TouchToPlay.PROTECT);
        assertThat(browse.protectsQueueOnTouch(PLAYER, Optional.empty())).isTrue();
    }

    /** Perl: return 1 if $pref == 1 || !$client — without a player every mode but REPLACE protects */
    @Test
    void touch_withoutPlayer_everyModeButReplaceProtects() {
        for (TouchToPlay mode : TouchToPlay.values()) {
            assertThat(browse.protectsQueueOnTouch(Optional.empty(), Optional.of(mode))).as(mode.name())
                    .isEqualTo(mode != TouchToPlay.REPLACE);
        }
    }
}
