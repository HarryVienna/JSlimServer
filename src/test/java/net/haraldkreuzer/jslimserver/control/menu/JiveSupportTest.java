package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerBrowse;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name;
import net.haraldkreuzer.jslimserver.control.menu.MenuActions.Variable;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The wire side of touch-to-play and of the album order of Jive: the request parameter and the setting as the LMS
 * names them. The rule itself is the core's (QueueViewTest, PlayerBrowseTest).
 */
class JiveSupportTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");

    private final SettingsStore settings = mock(SettingsStore.class);
    private final PlayerBrowse browse = mock(PlayerBrowse.class);
    private final JiveSupport jive = new JiveSupport(settings, browse);
    private final Player player = mock(Player.class);

    JiveSupportTest() {
        when(player.id()).thenReturn(ID);
    }

    private static Request request(Player player, Map<String, Object> params) {
        return new Request(player, Operation.of("browselibrary", false), new HashMap<>(params));
    }

    @Test
    void withoutTheParameter_theSettingsOfThePlayerDecide() {
        when(browse.protectsQueueOnTouch(Optional.of(ID), Optional.empty())).thenReturn(true);
        assertThat(jive.defeatDestructiveTouchToPlay(request(player, Map.of()), player)).isTrue();
    }

    /** Perl: $request->getParam('defeatDestructiveTouchToPlay'), 0–4 */
    @Test
    void theNumberAskedFor_isTheMode() {
        when(browse.protectsQueueOnTouch(Optional.of(ID), Optional.of(TouchToPlay.REPLACE))).thenReturn(false);
        when(browse.protectsQueueOnTouch(Optional.of(ID), Optional.of(TouchToPlay.PROTECT_WHILE_PLAYING_LONG_QUEUE)))
                .thenReturn(true);
        assertThat(jive.defeatDestructiveTouchToPlay(
                request(player, Map.of("defeatDestructiveTouchToPlay", "3")), player)).isTrue();
        assertThat(jive.defeatDestructiveTouchToPlay(
                request(player, Map.of("defeatDestructiveTouchToPlay", 0)), player)).isFalse();
    }

    /** no client sends another value; it asks for nothing */
    @Test
    void anotherValue_asksForNoMode() {
        when(browse.protectsQueueOnTouch(Optional.of(ID), Optional.empty())).thenReturn(true);
        assertThat(jive.defeatDestructiveTouchToPlay(
                request(player, Map.of("defeatDestructiveTouchToPlay", "5")), player)).isTrue();
        assertThat(jive.defeatDestructiveTouchToPlay(
                request(player, Map.of("defeatDestructiveTouchToPlay", "x")), player)).isTrue();
    }

    @Test
    void withoutPlayer_noPlayerToAsk() {
        when(browse.protectsQueueOnTouch(Optional.empty(), Optional.empty())).thenReturn(true);
        assertThat(jive.defeatDestructiveTouchToPlay(request(null, Map.of()), null)).isTrue();
        when(browse.playWholeAlbum(Optional.empty())).thenReturn(true);
        assertThat(jive.playWholeAlbum(null)).isTrue();
    }

    /** Perl: jivealbumsort artistalbum */
    @Test
    void theAlbumOrderOfJive_isTheLibrarysSetting() {
        LibrarySettings library = LibrarySettings.DEFAULTS.withBrowse(
                LibrarySettings.DEFAULTS.browse().withJiveAlbumSort(LibrarySettings.Browse.JiveAlbumSort.ARTIST_ALBUM));
        when(settings.get(LibrarySettings.AREA)).thenReturn(library);
        assertThat(jive.jiveAlbumSort()).isEqualTo(AlbumSort.ARTISTALBUM);
    }

    // =================================================================================================================
    // the prelude of XMLBrowser cliQuery
    // =================================================================================================================

    private Request browse(String sub, Map<String, Object> params) {
        return new Request(player, Operation.of("browselibrary", sub, true),
                new HashMap<>(params));
    }

    /** Perl: touch-to-play is a play command; a client that cannot map go gets _method play and goNow */
    @Test
    void touchToPlay_playsAndGoesToNowPlaying() {
        Request request = browse("items", Map.of("touchToPlay", "1", "item_id", "a1b2c3d4.3.7", "menu", "browselibrary"));

        assertThat(jive.prepare(request, "browselibrary")).isTrue();
        assertThat(request.getParam("_method")).isEqualTo("play");
        assertThat(request.getResult("goNow")).isEqualTo("nowPlaying");
        assertThat(request.getParam("item_id")).isEqualTo("a1b2c3d4.3.7");
    }

    /** Perl: playtrackalbum — the list from the entry: item_id without the last node, which becomes playIndex */
    @Test
    void touchToPlay_wholeAlbum_playsTheListFromTheEntry() {
        Request request = browse("items", Map.of("touchToPlay", "1", "item_id", "a1b2c3d4.3.7"));
        when(browse.playWholeAlbum(Optional.of(ID))).thenReturn(true);

        jive.prepare(request, "browselibrary");

        assertThat(request.getParam("item_id")).isEqualTo("a1b2c3d4.3");
        assertThat(request.getParam("playIndex")).isEqualTo("7");
    }

    /** Perl: touchToPlaySingle, or an add of the play controls (xmlBrowseInterimCM) — nothing changes */
    @Test
    void touchToPlaySingle_orInterim_leaveTheRequest() {
        Request single = browse("items", Map.of("touchToPlay", "1", "touchToPlaySingle", "1", "item_id", "x.3.7"));
        when(browse.playWholeAlbum(Optional.of(ID))).thenReturn(true);
        jive.prepare(single, "browselibrary");
        assertThat(single.getParam("item_id")).isEqualTo("x.3.7");

        Request interim = browse("items", Map.of("touchToPlay", "1", "xmlBrowseInterimCM", "1", "item_id", "x.3.7"));
        assertThat(jive.prepare(interim, "browselibrary")).isFalse();
        assertThat(interim.getParam("_method")).isNull();
    }

    /** Perl: a playlist command is one; with touchToPlay only play is touch-to-play, add stays add */
    @Test
    void playlistCommand_isAPlayCommand_addStaysAdd() {
        Request add = browse("playlist", Map.of("_method", "add", "touchToPlay", "1", "item_id", "x.3.7"));
        when(browse.playWholeAlbum(Optional.of(ID))).thenReturn(true);

        assertThat(jive.prepare(add, "browselibrary")).isTrue();
        assertThat(add.getParam("item_id")).isEqualTo("x.3.7");
        assertThat(add.getResult("goNow")).isNull();
    }

    /** Perl: Bug 14100 — tagged params SqueezePlay put into _index and _quantity are restored */
    @Test
    void newWindowParams_areRestored() {
        Request request = browse("items", Map.of("_index", "item_id:5", "_quantity", "menu:browselibrary"));

        jive.prepare(request, "browselibrary");

        assertThat(request.getParam("item_id")).isEqualTo("5");
        assertThat(request.getParam("menu")).isEqualTo("browselibrary");
    }

    // =================================================================================================================
    // the actions of a feed and of an item
    // =================================================================================================================

    private static final MenuActions.Action LOAD = MenuActions.Action.of(List.of("playlistcontrol"),
            Map.of("cmd", "load", "album_id", 7));

    /** Perl: _makeAction — command, fixed params with menu 1, player 0, nextWindow */
    @Test
    void anAction_isDrawnWithItsCommandAndParams() {
        MenuActions actions = MenuActions.some().with(Name.PLAY, LOAD).build();

        assertThat(JiveSupport.makeAction(actions, Name.PLAY, null, false, "nowPlaying")).isEqualTo(Map.of(
                "cmd", List.of("playlistcontrol"), "params", Map.of("cmd", "load", "album_id", 7, "menu", 1),
                "player", 0, "nextWindow", "nowPlaying"));
        assertThat(JiveSupport.makeAction(actions, Name.ADD, null, false, null)).isNull();
    }

    /** Perl: _makeAction — an action without command is the string none; the info opens as context menu */
    @Test
    void anActionWithoutCommand_isNone_info_isAContextMenu() {
        MenuActions actions = MenuActions.all().with(Name.INFO, MenuActions.Action.NONE)
                .with(Name.ITEMS, MenuActions.Action.of(List.of("trackinfo", "items"), Map.of())).build();

        assertThat(JiveSupport.makeAction(actions, Name.INFO, null, true, null)).isEqualTo("none");
        assertThat(JiveSupport.makeAction(actions, Name.ITEMS, null, true, null)).isEqualTo(Map.of(
                "cmd", List.of("trackinfo", "items"), "params", Map.of("menu", 1), "player", 0,
                "window", Map.of("isContextMenu", 1)));
    }

    /**
     * Perl: _makeAction with $actionParamsNeeded — the variables of the action, else the commonVariables of the feed,
     * become the itemsParams of the entries; an empty list of variables is one too (an array ref is true)
     */
    @Test
    void theVariables_becomeTheItemsParams() {
        Variable id = new Variable("album_id", "id");
        Variable index = new Variable("play_index", "play_index");
        MenuActions actions = MenuActions.all(id).with(Name.PLAY, LOAD).with(Name.PLAYALL, LOAD.taking(index))
                .with(Name.ADDALL, LOAD.taking()).build();
        Map<String, List<Variable>> needed = new LinkedHashMap<>();

        assertThat(JiveSupport.makeAction(actions, Name.PLAY, needed, false, null))
                .asInstanceOf(InstanceOfAssertFactories.MAP).containsEntry("itemsParams", "commonParams");
        assertThat(JiveSupport.makeAction(actions, Name.PLAYALL, needed, false, null))
                .asInstanceOf(InstanceOfAssertFactories.MAP).containsEntry("itemsParams", "playallParams");
        assertThat(JiveSupport.makeAction(actions, Name.ADDALL, needed, false, null))
                .asInstanceOf(InstanceOfAssertFactories.MAP).containsEntry("itemsParams", "addallParams");
        assertThat(needed).containsExactly(Map.entry("commonParams", List.of(id)),
                Map.entry("playallParams", List.of(index)), Map.entry("addallParams", List.of()));
    }

    /** Perl: findAction / _makePlayAction — the variables of the action, else the commonVariables of the feed */
    @Test
    void anActionFound_takesItsVariablesOrTheCommonOnes() {
        Variable id = new Variable("album_id", "id");
        Variable index = new Variable("play_index", "play_index");
        MenuActions actions = MenuActions.all(id).with(Name.PLAY, LOAD).with(Name.PLAYALL, LOAD.taking(index)).build();

        assertThat(actions.find(Name.PLAY)).contains(LOAD.taking(id));
        assertThat(actions.find(Name.PLAYALL)).contains(LOAD.taking(index));
        assertThat(actions.find(Name.ADD)).isEmpty();
    }
}
