package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritePath;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritesMenu;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryList;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryPlays;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.menu.search.GlobalSearch;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerBrowse;
import net.haraldkreuzer.jslimserver.core.player.PlayerTitles;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.TextInput;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The menus of the core on a player's display (Perl: Slim::Buttons::XMLBrowser on the feeds of BrowseLibrary and the
 * info menus): the lines, right, play / add, create_mix and the searches
 */
class MenuScreensTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:04");

    private static final LibraryRef ARTISTS = new LibraryRef.Artists(LibraryFilter.NONE, null);
    private static final LibraryRef PLACEBO_ALBUMS = new LibraryRef.Albums(LibraryFilter.NONE.withArtist(7L), null, null);
    private static final LibraryEntry PLACEBO = new LibraryEntry(MenuText.text("Placebo"), null, null, "PLACEBO",
            new LibraryObject.Artist(7, "Placebo"), PLACEBO_ALBUMS, null);
    private static final LibraryEntry PORTISHEAD = new LibraryEntry(MenuText.text("Portishead"), null, null,
            "PORTISHEAD", new LibraryObject.Artist(8, "Portishead"), null, null);

    private final MyMusic myMusic = mock(MyMusic.class);
    private final LibraryPlays plays = mock(LibraryPlays.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final NowPlaying nowPlaying = mock(NowPlaying.class);
    private final InfoMenus infoMenus = mock(InfoMenus.class);
    private final GlobalSearch globalSearch = mock(GlobalSearch.class);
    private final Favorites favorites = mock(Favorites.class);
    private final PlayerTitles titles = mock(PlayerTitles.class);
    private final Display display = mock(Display.class);
    private final Player player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final MenuScreens screens;

    MenuScreensTest() {
        PlayerSettingsService playerSettings = mock(PlayerSettingsService.class);
        when(playerSettings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        when(store.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);
        Widgets widgets = new Widgets(mock(Buttons.class), playerSettings, mock(PlayerMailboxes.class), store,
                TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        screens = new MenuScreens(widgets, myMusic, plays, control, nowPlaying, store,
                new PlayerBrowse(store, playerSettings, mock(PlayerQueries.class)),
                infoMenus, globalSearch, TestTexts.TRANSLATIONS, TestTexts.MENU_TEXTS,
                mock(FavoritesMenu.class), mock(RemoteTrackInfo.class), favorites, titles);

        when(myMusic.open(eq(ARTISTS), any())).thenReturn(
                LibraryList.of(MenuText.text("Artists"), LibraryFilter.NONE, List.of(PLACEBO, PORTISHEAD)));
        when(myMusic.open(eq(PLACEBO_ALBUMS), any())).thenReturn(
                LibraryList.of(MenuText.text("Placebo"), LibraryFilter.NONE, List.of()));
        when(nowPlaying.screen(player)).thenAnswer(call -> new Screen() {
            @Override
            public String name() {
                return NowPlaying.NAME;
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        });

        TestDisplays.attach(player, display);
        when(display.symbols(anyString())).thenAnswer(call -> call.getArgument(0));
        when(display.displayWidth()).thenReturn(100);
        when(display.measureText(anyString(), anyInt())).thenAnswer(call -> ((String) call.getArgument(0)).length() * 10);
        ScreenStack.of(player).push(Screen.NONE);
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    /** a button of the player, handled in its mailbox like a key press from the device */
    private void press(String button) {
        mailboxes.of(ID).run(() -> list().button(button));
    }

    private Screen top() {
        return ScreenStack.of(player).top().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private ChoiceList<Object> list() {
        return (ChoiceList<Object>) top();
    }

    /** The line the display shows for the selected entry */
    private String shown() {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        return lines.getValue().line1;
    }

    /** The lines of all entries of the list, stepping down through it from its first one */
    private List<String> lines() {
        ChoiceList<Object> list = list();
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < list.items().size(); i++) {
            lines.add(shown());
            press("down");
        }
        return lines;
    }

    private void openArtists() {
        ScreenStack.of(player).push(screens.node(player, ARTISTS, "Artists"));
    }

    @Test
    void aNodeOfMyMusicShowsItsEntries_rightOpensTheListOfTheEntry() {
        openArtists();
        assertThat(lines()).containsExactly("Placebo", "Portishead");

        press("exit_right");
        verify(myMusic).open(eq(PLACEBO_ALBUMS), any());
        // an empty list that is no page of the library: the list shows "Empty"
        assertThat(list().items()).isEmpty();
        assertThat(shown()).isEqualTo(TestTexts.TRANSLATIONS.text(player.profile(), "EMPTY"));

        // an entry that opens nothing bumps
        ScreenStack.of(player).popRight();
        press("down");
        press("exit_right");
        verify(display).bumpRight();
    }

    @Test
    void playPutsTheEntryIntoTheQueueAndShowsNowPlaying() {
        LibraryPlays.QueueChange change = mock(LibraryPlays.QueueChange.class);
        when(plays.of(eq(ARTISTS), any(), eq(List.of(PLACEBO, PORTISHEAD)), eq(PLACEBO), eq(Placement.PLAY),
                anyBoolean())).thenReturn(Optional.of(change));
        openArtists();

        press("play");

        verify(plays).execute(player, change, Placement.PLAY);
        assertThat(top().name()).isEqualTo(NowPlaying.NAME);
    }

    @Test
    void addWithNothingToPutIntoTheQueueBumps() {
        when(plays.of(any(), any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());
        openArtists();

        press("add");

        verify(plays, never()).execute(any(), any(), any());
        verify(display).bumpRight();
    }

    @Test
    void anInfoMenuLeavesOutThePlayControls_labelsItsDetails_breaksLongTexts() {
        DisplayEntry.Folder menu = new DisplayEntry.Folder(MenuText.text("About"), List.of(
                new DisplayEntry.Enqueue(MenuText.text("Play"), new DisplayEntry.Playable.Track(1), Placement.PLAY),
                new DisplayEntry.QueueEntry(MenuText.text("Jump"), new DisplayEntry.QueueOp.Jump(0)),
                new DisplayEntry.Detail("ARTIST", MenuText.text("Placebo")),
                new DisplayEntry.LongText("COMMENT", MenuText.text("one two three"))));

        ScreenStack.of(player).push(screens.menu(player, menu));

        String artist = TestTexts.TRANSLATIONS.text(player.profile(), "ARTIST")
                + TestTexts.TRANSLATIONS.text(player.profile(), "COLON");
        assertThat(lines().getFirst()).isEqualTo(artist + " Placebo");
        // the comment in lines of at most 10 characters (100 pixels at 10 each)
        assertThat(lines().subList(1, lines().size())).allSatisfy(line -> assertThat(line.length()).isLessThanOrEqualTo(10));
        assertThat(String.join(" ", lines().subList(1, lines().size()))).endsWith("one two three");
    }

    @Test
    void createMixOfATrackShowsItsTrackInfo() {
        when(infoMenus.track(any(), eq(InfoMenus.TrackSubject.of(5)))).thenReturn(Optional.of(new InfoMenus.TrackMenu(
                new DisplayEntry.Folder(MenuText.text("Track"), List.of(new DisplayEntry.Text(MenuText.text("Teardrop")))),
                Optional.empty())));
        BrowseNode.Folder menu = new BrowseNode.Folder(MenuText.text("Songs"), List.of(new BrowseNode.TrackEntry(
                MenuText.text("Teardrop"), null, null, 5, "file:///teardrop.flac", null, null, true)));
        ScreenStack.of(player).push(screens.browseMenu(player, menu));

        press("create_mix");

        assertThat(lines()).containsExactly("Teardrop");
    }

    /**
     * Perl: the lookupRef of gotOPML — a track of the library in the title format of the player, else its name, made
     * when the line is shown; a file of a music folder by its file name (no hasMetadata)
     */
    @Test
    void aTrackShowsInTheTitleFormatOfThePlayerWhenItIsShown_aFileByItsName() {
        LibraryRef songs = new LibraryRef.Tracks(LibraryFilter.NONE, null, null);
        when(myMusic.open(eq(songs), any())).thenReturn(LibraryList.of(MenuText.text("Songs"), LibraryFilter.NONE,
                List.of(new BrowseNode.TrackEntry(MenuText.text("Teardrop"), null, null, 5, "file:///teardrop.flac", 0,
                                null, true),
                        new BrowseNode.TrackEntry(MenuText.text("Angel"), null, null, 6, "file:///angel.flac", 1, null,
                                true),
                        new BrowseNode.TrackEntry(MenuText.text("03 Inertia Creeps.flac"), null, null, 7,
                                "file:///03%20Inertia%20Creeps.flac", null, null, false))));
        when(titles.standardTitle(ID, 5)).thenReturn(Optional.of("1. Massive Attack - Teardrop"));
        ScreenStack.of(player).push(screens.node(player, songs, "Songs"));

        assertThat(shown()).isEqualTo("1. Massive Attack - Teardrop");
        verify(titles, never()).standardTitle(ID, 6);
        assertThat(lines()).containsExactly("1. Massive Attack - Teardrop", "Angel", "03 Inertia Creeps.flac");
        verify(titles, never()).standardTitle(ID, 7);
    }

    /** Perl: the info action of the feed — the artist's info menu; an entry without one bumps */
    @Test
    void createMixOfAnEntryShowsTheInfoMenuOfItsObject() {
        when(infoMenus.menu(any(), eq(new InfoMenus.Subject.Artist(7)))).thenReturn(Optional.of(
                new DisplayEntry.Folder(MenuText.text("Placebo"), List.of(new DisplayEntry.Text(MenuText.text("Albums: 3"))))));
        when(infoMenus.menu(any(), eq(new InfoMenus.Subject.Artist(8)))).thenReturn(Optional.empty());
        openArtists();

        press("create_mix");
        assertThat(lines()).containsExactly("Albums: 3");

        ScreenStack.of(player).popRight();
        press("down");
        press("create_mix");
        verify(display).bumpRight();
    }

    @Test
    void theGlobalSearchListsWhatTheWordsFind_withoutWordsItBumps() {
        when(globalSearch.menu(any(), eq("ABBA"))).thenReturn(
                new BrowseNode.Folder(MenuText.text("ABBA"), List.of(new BrowseNode.Text(MenuText.text("Waterloo")))));
        TextInput input = (TextInput) screens.globalSearch(player);
        ScreenStack.of(player).push(input.text("ABBA"));

        input.exit("nextChar");
        assertThat(lines()).containsExactly("Waterloo");

        TextInput empty = (TextInput) screens.globalSearch(player);
        ScreenStack.of(player).push(empty);
        empty.exit("nextChar");
        verify(display).bumpRight();
    }

    @Test
    void saveToFavoritesAddsTheFavorite() {
        DisplayEntry.Folder menu = new DisplayEntry.Folder(MenuText.text("Track"), List.of(new DisplayEntry.FavoriteEntry(
                MenuText.text("Save to Favorites"), "file:///teardrop.flac", "Teardrop", false)));
        ScreenStack.of(player).push(screens.menu(player, menu));

        press("exit_right");

        verify(favorites).add(new Playable("file:///teardrop.flac", "Teardrop", UrlKind.AUDIO, Optional.empty(), Optional.empty()));
    }

    /**
     * The place of the favorite is found when Right deletes, not when the question opens: another client may change
     * the favorites in between (here one before it is deleted), and the place found before would delete another.
     */
    @Test
    void removeFromFavorites_deletesTheFavoriteWhereItIsWhenRightIsPressed() {
        DisplayEntry.Folder menu = new DisplayEntry.Folder(MenuText.text("Track"), List.of(new DisplayEntry.FavoriteEntry(
                MenuText.text("Remove from Favorites"), "file:///teardrop.flac", "Teardrop", true)));
        when(favorites.find("file:///teardrop.flac")).thenReturn(Optional.of(FavoritePath.of(2)));
        ScreenStack.of(player).push(screens.menu(player, menu));
        press("exit_right");
        press("down");

        when(favorites.find("file:///teardrop.flac")).thenReturn(Optional.of(FavoritePath.of(1)));
        press("exit_right");

        verify(favorites).delete(FavoritePath.of(1));
        verify(favorites, never()).delete(FavoritePath.of(2));
    }

    @Test
    void lazyMenuLoadsOffThePlayersMailboxAndPushesBackOnIt() throws Exception {
        ScreenStack.of(player).mailbox(mailboxes.of(ID));
        var loaderThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
        var loaded = new java.util.concurrent.CountDownLatch(1);
        BrowseNode.Lazy lazy = new BrowseNode.Lazy(MenuText.text("Radio"), () -> {
            loaderThread.set(Thread.currentThread());
            loaded.countDown();
            return List.of(new BrowseNode.Text(MenuText.text("SWR3")));
        });
        ScreenStack.of(player).push(screens.browseMenu(player, new BrowseNode.Folder(MenuText.text("Root"), List.of(lazy))));

        var mailboxThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
        mailboxes.of(ID).run(() -> {
            mailboxThread.set(Thread.currentThread());
            list().button("exit_right");
        });

        assertThat(loaded.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(loaderThread.get()).isNotSameAs(mailboxThread.get());
        for (int i = 0; i < 50; i++) {
            if (mailboxes.of(ID).call(() -> list().items().size() == 1 && shown().equals("SWR3"))) break;
            Thread.sleep(20);
        }
        assertThat(mailboxes.of(ID).call(this::lines)).containsExactly("SWR3");
    }
}
