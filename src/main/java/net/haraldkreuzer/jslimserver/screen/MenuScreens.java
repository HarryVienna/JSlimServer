package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.screen.runtime.Scroll;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritesMenu;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibrarySearch;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Target;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.Subject;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.TrackSubject;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryFavorite;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryList;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryPlays;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.menu.search.GlobalSearch;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerTitles;
import net.haraldkreuzer.jslimserver.core.player.PlayerBrowse;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Overlay;
import net.haraldkreuzer.jslimserver.screen.widget.TextInput;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.function.SingletonSupplier;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The menus of the core on a player's display: a list of My Music and an info menu, each a list to choose from (Perl:
 * Slim::Buttons::XMLBrowser with INPUT.Choice on the feeds of Slim::Menu::BrowseLibrary and the info menus): the
 * title with the count, an arrow for an entry that opens a list, a note for one that plays; right opens, play / add
 * put into the queue, create_mix shows the info menu of the entry; a search asks for the words first. The home menu
 * and the settings are {@link HomeScreens}.
 */
@Component
public class MenuScreens implements NowPlaying.TrackInfoOpener {

    private static final Logger LOGGER = LoggerFactory.getLogger(MenuScreens.class);
    private static final String LIST = "INPUT.Choice";
    private static final String TEXT = "INPUT.Text";

    /**
     * A line of a list: the entry and what the line shows (an info menu breaks a long text into several lines; Perl
     * gotOPML, the items of a wrapped item)
     */
    private record Row(MenuItem item, Supplier<String> label) {

        static Row of(MenuItem item, String text) {
            return new Row(item, () -> text);
        }

        /** A line whose text is made when it is first shown and then kept (Perl: lookupRef of gotOPML) */
        static Row lazy(MenuItem item, Supplier<String> label) {
            return new Row(item, SingletonSupplier.of(label));
        }

        String text() {
            return label.get();
        }
    }

    /** What a list of the screen is: a list of My Music (its address and the list) or an info menu */
    private record Source(LibraryRef ref, LibraryList list, boolean nodeLevel) {
    }

    private final Widgets widgets;
    private final MyMusic myMusic;
    private final LibraryPlays plays;
    private final PlayerControl control;
    private final NowPlaying nowPlaying;
    private final SettingsStore settings;
    private final PlayerBrowse browse;
    private final InfoMenus infoMenus;
    private final GlobalSearch globalSearch;
    private final Translations translations;
    private final MenuTexts menuTexts;
    private final FavoritesMenu favoritesMenu;
    private final RemoteTrackInfo remoteTrackInfo;
    private final Favorites favorites;
    private final PlayerTitles titles;

    public MenuScreens(Widgets widgets, MyMusic myMusic, LibraryPlays plays, PlayerControl control,
                       NowPlaying nowPlaying, SettingsStore settings, PlayerBrowse browse,
                       InfoMenus infoMenus, GlobalSearch globalSearch,
                       Translations translations, MenuTexts menuTexts, FavoritesMenu favoritesMenu,
                       RemoteTrackInfo remoteTrackInfo, Favorites favorites, PlayerTitles titles) {
        this.titles = titles;
        this.favorites = favorites;
        this.remoteTrackInfo = remoteTrackInfo;
        this.favoritesMenu = favoritesMenu;
        this.menuTexts = menuTexts;
        this.translations = translations;
        this.widgets = widgets;
        this.myMusic = myMusic;
        this.plays = plays;
        this.control = control;
        this.nowPlaying = nowPlaying;
        this.settings = settings;
        this.browse = browse;
        this.infoMenus = infoMenus;
        this.globalSearch = globalSearch;
    }

    // =================================================================================================================
    // the screens
    // =================================================================================================================

    /**
     * A node of My Music with its title (Perl: BrowseLibrary setMode — xmlbrowser with the top level feed; its entries
     * lose the artist name unless the node wants it, wantMetadata)
     */
    public Screen node(Player player, LibraryRef ref, String title) {
        return library(player, ref, title, true);
    }

    /** A list of My Music opened from another one (Perl: the items action of the feed with feedMode, wantMetadata) */
    public Screen library(Player player, LibraryRef ref, String title) {
        return library(player, ref, title, false);
    }

    private Screen library(Player player, LibraryRef ref, String title, boolean nodeLevel) {
        return library(player, ref, title, nodeLevel, true);
    }

    /**
     * remember: the list keeps its position for the next time (Perl: INPUT.Choice with the modeName of the feed); a list
     * a favorite opens starts at the top each time (seen at the LMS 8.3.0: the feed of _dbItem)
     */
    private Screen library(Player player, LibraryRef ref, String title, boolean nodeLevel, boolean remember) {
        LibraryList list = myMusic.open(ref, new MenuContext(player, false));
        List<BrowseNode> entries = list.page(ListPage.Range.ALL).items();
        Source source = new Source(ref, list, nodeLevel);
        List<Row> rows = new ArrayList<>();
        for (BrowseNode entry : entries) rows.add(Row.lazy(entry, () -> label(player, source, entry)));
        // Perl: _generic — an empty list of the library is one text item "Empty" with a title and no name, which
        // INPUT.Choice shows as an empty line
        if (rows.isEmpty() && list.paged()) rows.add(Row.of(new BrowseNode.Text(MenuText.text("")), null));
        String header = list.title() != null ? menuTexts.render(list.title(), TextForm.of(player.profile())) : title;
        return choiceList(player, header, rows, source, remember ? "MenuScreen:" + ref : null);
    }

    /**
     * The global search (Perl: Slim::Buttons::GlobalSearch — INPUT.Text for the words, then the menu of
     * Slim::Menu::GlobalSearch in the xmlbrowser)
     */
    public Screen globalSearch(Player player) {
        return searchInput(player, () -> translations.text(player.profile(), "GLOBAL_SEARCH"),
                words -> browseMenu(player, globalSearch.menu(new MenuContext(player, false), words)));
    }

    /**
     * The search of a feed (Perl: XMLBrowser with an item of type search — INPUT.Text for the words, then the
     * entries the search finds), like the global search
     */
    private Screen feedSearch(Player player, BrowseNode.Search search, String title) {
        return searchInput(player, () -> title, words -> browseMenu(player,
                new BrowseNode.Folder(MenuText.text(words), search.results().apply(words)), title));
    }

    /**
     * Perl: INPUT.Text for the words of a search — left leaves it, right shows what the words find; without words
     * it bumps ("Don't allow null search string")
     */
    private Screen searchInput(Player player, Supplier<String> header, Function<String, Screen> found) {
        TextInput input = widgets.textInput(player, TEXT)
                .header(header)
                .chars(TextInput.UPPER_CHARS)
                .numberLetters(TextInput.NUMBER_LETTERS_UPPER);
        input.onExit((words, exitType) -> {
            switch (exitType.toLowerCase(Locale.ROOT)) {
                case "backspace" -> ScreenStack.of(player).popRight();
                case "nextchar" -> {
                    if (words == null || words.isEmpty()) bump(player);
                    else ScreenStack.of(player).push(found.apply(words));
                }
                default -> bump(player);
            }
        });
        return input;
    }

    /**
     * The favorites (Perl: Slim::Plugin::Favorites::Plugin setMode — xmlbrowser with the favorites, title FAVORITES;
     * favorites of the library open their lists)
     */
    public Screen favorites(Player player) {
        return browseMenu(player, favoritesMenu.menu(null, true), translations.text(player.profile(), "FAVORITES"));
    }

    /** The system information (Perl: Slim::Buttons::Information — xmlbrowser with Slim::Menu::SystemInfo) */
    public Screen information(Player player) {
        return menu(player, infoMenus.system(new MenuContext(player, false)));
    }

    /** An info menu (Perl: TrackInfo, Information … — xmlbrowser with the menu as OPML) */
    public Screen menu(Player player, DisplayEntry.Folder menu) {
        return menu(player, menu, menuTexts.render(menu.title(), TextForm.of(player.profile())));
    }

    private Screen menu(Player player, DisplayEntry.Folder menu, String header) {
        return itemList(player, menu.items(), header);
    }

    /** A browsable folder menu (favorites, global search, plugin feed) */
    public Screen browseMenu(Player player, BrowseNode.Folder menu) {
        return browseMenu(player, menu, menuTexts.render(menu.title(), TextForm.of(player.profile())));
    }

    private Screen browseMenu(Player player, BrowseNode.Folder menu, String header) {
        return itemList(player, menu.items(), header);
    }

    private Screen itemList(Player player, List<? extends MenuItem> items, String header) {
        Display display = Display.of(player).orElse(null);
        List<Row> rows = new ArrayList<>();
        for (MenuItem item : items) {
            // Perl gotOPML: a playcontrol item is not for ip3k (the entries to play, add and jump)
            if (item instanceof DisplayEntry.Enqueue) continue;
            if (item instanceof DisplayEntry.QueueEntry q && q.op() instanceof DisplayEntry.QueueOp.Jump) continue;
            String text = infoLabel(player, item);
            if (item instanceof DisplayEntry.LongText && display != null) {
                // Perl: _breakItemIntoLines — the text in lines that fit the display, one entry each
                for (String line : wrap(display, text)) rows.add(Row.of(new DisplayEntry.Text(MenuText.text(line)), line));
            } else {
                rows.add(Row.of(item, text));
            }
        }
        return choiceList(player, header, rows, null, "MenuScreen:" + header);
    }

    private ChoiceList<Row> choiceList(Player player, String header, List<Row> rows, Source source, String remember) {
        ChoiceList<Row> list = widgets.choiceList(player, LIST, rows)
                .header(() -> header)
                .label(Row::text)
                .overlay(row -> overlay(player, row))
                .count()
                .remember(remember, row -> row.text() != null ? row.text() : "")
                // Perl: Slim::Buttons::Common 'favorites' add — what a preset of the selected entry keeps
                .playable(row -> LibraryFavorite.of(row.item(), menuTexts));
        // if a list has textkeys, use them for the number keys (Perl: isSorted with textkeyRef)
        if (source != null && sorted(source.ref()) && !rows.isEmpty() && sortKey(rows.getFirst().item()) != null) {
            list.sorted(row -> sortKey(row.item()) != null ? sortKey(row.item()) : row.text());
        }
        return list
                .onRight(row -> right(player, row, source))
                .onPlay((row, arg) -> play(player, list, row, source, Placement.PLAY))
                .onAdd((row, arg) -> play(player, list, row, source, "single".equals(arg) ? Placement.END : Placement.NEXT))
                .onCreateMix((row, arg) -> info(player, row, source));
    }

    // =================================================================================================================
    // what a line shows
    // =================================================================================================================

    /**
     * Perl: the lookupRef of gotOPML — the name; an album with "(year)" and "BY artist" if the server wants them (prefs
     * showYear, showArtist): the artist of the album where the list keeps it (wantMetadata), else its second line
     */
    private String label(Player player, Source source, MenuItem entry) {
        String name = menuTexts.render(entry.title(), TextForm.of(player.profile()));
        if (entry instanceof TrackEntry t && t.byTitle()) return trackLabel(player, t, name);
        if (entry instanceof LibraryEntry e && e.object() instanceof LibraryObject.Album album) {
            ServerSettings.Text text = settings.get(ServerSettings.AREA).text();
            if (text.showYear() && album.year() != null && album.year() != 0) name += " (" + album.year() + ")";
            boolean keepsArtist = !source.nodeLevel()
                    || source.ref() instanceof LibraryRef.Albums a && a.sort() == AlbumSort.NEW;
            String line2 = e.line2() != null ? menuTexts.render(e.line2(), TextForm.of(player.profile())) : null;
            String artist = keepsArtist && album.artist() != null ? album.artist() : line2;
            if (text.showArtist() && artist != null && !artist.isEmpty()) {
                name += " " + translations.text(player.profile(), "BY") + " " + artist;
            }
        }
        return name;
    }

    /**
     * Perl: the lookupRef of gotOPML for an item with hasMetadata 'track' — standardTitle($client, undef, $item) ||
     * $item->{name}: a track of the library in the title format of the player
     */
    private String trackLabel(Player player, TrackEntry entry, String name) {
        return titles.standardTitle(player.id(), entry.trackId()).orElse(name);
    }

    /** Perl gotOPML: a label in front of the name ("Artist: Placebo") */
    private String infoLabel(Player player, MenuItem item) {
        String name = menuTexts.render(item.title(), TextForm.of(player.profile()));
        String label = switch (item) {
            case DisplayEntry.Detail d -> d.label();
            case DisplayEntry.LongText t -> t.label();
            case DisplayEntry.Browse b -> b.label();
            case DisplayEntry.FileLocation f -> "LOCATION";
            default -> null;
        };
        if (label == null || name.isEmpty()) return name;
        return translations.text(player.profile(), label) + translations.text(player.profile(), "COLON") + " " + name;
    }

    /** Perl: _breakItemIntoLines($client, $item) — words into lines that fit the display */
    private static List<String> wrap(Display display, String text) {
        List<String> lines = new ArrayList<>();
        String current = "";
        for (String word : text.trim().split("\\s+")) {
            if (word.isEmpty()) continue;
            String next = current + " " + word;
            if (display.measureText(next, 2) > display.displayWidth()) {
                lines.add(current.trim());
                current = word;
            } else {
                current = next;
            }
        }
        if (!current.isEmpty()) lines.add(current.trim());
        return lines;
    }

    /** Perl: overlaySymbol — the arrow for more levels below, the note for something to play, nothing for text */
    private static Overlay overlay(Player player, Row row) {
        Display display = Display.of(player).orElse(null);
        if (display == null) return Overlay.NONE;
        String symbol = switch (row.item()) {
            case LibraryEntry e -> e.opens() != null ? "rightarrow" : "notesymbol";
            case TrackEntry t -> "notesymbol";
            case LibrarySearch s -> "rightarrow";
            case DisplayEntry.Folder f -> "rightarrow";
            case DisplayEntry.Lazy l -> "rightarrow";
            case BrowseNode.Folder f -> "rightarrow";
            case BrowseNode.Lazy l -> "rightarrow";
            case BrowseNode.Search q -> "rightarrow";
            // Perl: a browse item is a playlist with the url 'blabla' — audio, not a feed
            case DisplayEntry.Browse b -> "notesymbol";
            // Perl: a feed (url a code ref) or a link has levels below, audio and playlists play (hasAudio)
            case BrowseNode.UrlEntry u -> u.opens() != null || u.kind() == UrlKind.LINK ? "rightarrow" : "notesymbol";
            // Perl: the favorites entry of an info menu is a link
            case DisplayEntry.FavoriteEntry f -> "rightarrow";
            default -> null;
        };
        return symbol != null ? Overlay.text(display.symbols(symbol)) : Overlay.NONE;
    }

    /** Perl: the feeds with sorted => 1 — artists, genres, years, albums (not the new or random ones), folders, playlists */
    private static boolean sorted(LibraryRef ref) {
        return switch (ref) {
            case LibraryRef.Artists a -> true;
            case LibraryRef.Genres g -> true;
            case LibraryRef.Years y -> true;
            case LibraryRef.Albums a -> a.sort() == null || !a.sort().picks();
            case LibraryRef.Folder f -> true;
            case LibraryRef.Playlists p -> true;
            default -> false;
        };
    }

    private static String sortKey(MenuItem item) {
        return switch (item) {
            case LibraryEntry e -> e.sortKey();
            case TrackEntry t -> t.sortKey();
            case BrowseNode.FolderFile f -> f.sortKey();
            default -> null;
        };
    }

    // =================================================================================================================
    // what the buttons do
    // =================================================================================================================

    /**
     * Loads a lazy browse feed (which may perform network I/O, e.g. a radio directory) off the player's mailbox
     * and pushes the resulting submenu back on the mailbox if the player has not navigated away meanwhile.
     */
    void openLazyBrowse(Player player, MenuText menuTitle, Supplier<List<BrowseNode>> supplier, String title) {
        openLazy(player, menuTitle, supplier, title);
    }

    void openLazy(Player player, MenuText menuTitle, Supplier<? extends List<? extends MenuItem>> supplier, String title) {
        ScreenStack stack = ScreenStack.of(player);
        String header = title != null ? title : menuTexts.render(menuTitle, TextForm.of(player.profile()));
        Optional<PlayerMailbox> mailbox = stack.mailbox();
        if (mailbox.isEmpty()) {
            stack.push(itemList(player, supplier.get(), header));
            return;
        }
        Screen origin = stack.top().orElse(null);
        Thread.ofVirtual().name("menu-load-" + player.id()).start(() -> {
            try {
                List<? extends MenuItem> items = supplier.get();
                mailbox.get().post(() -> {
                    if (player.forgotten() || stack.top().orElse(null) != origin) return;
                    stack.push(itemList(player, items, header));
                });
            } catch (RuntimeException e) {
                LOGGER.warn("{}: loading lazy menu failed: {}", player.id(), e.getMessage());
                mailbox.get().post(() -> {
                    if (!player.forgotten() && stack.top().orElse(null) == origin) bump(player);
                });
            }
        });
    }

    /** Perl: onRight of gotOPML */
    private void right(Player player, Row row, Source source) {
        if (row == null) {
            bump(player);
            return;
        }
        String title = row.text();
        switch (row.item()) {
            case LibraryEntry e when e.opens() != null -> ScreenStack.of(player).push(library(player, e.opens(), title));
            case TrackEntry t -> trackInfo(player, t.trackId(), title);
            // Perl: a link of the global search — its feed with the words (searchParam)
            case LibrarySearch s when s.words() != null ->
                    ScreenStack.of(player).push(library(player, MyMusic.searched(s.finds(), s.words()), title));
            case LibrarySearch s -> search(player, s);
            case DisplayEntry.Folder f -> ScreenStack.of(player).push(menu(player, f, title));
            case DisplayEntry.Lazy l -> openLazy(player, l.title(), l.items(), title);
            case BrowseNode.Folder f -> ScreenStack.of(player).push(browseMenu(player, f, title));
            case BrowseNode.Lazy l -> openLazy(player, l.title(), l.items(), title);
            case BrowseNode.Search q -> ScreenStack.of(player).push(feedSearch(player, q, title));
            case DisplayEntry.Browse b -> ScreenStack.of(player).push(library(player, browsed(b), title));
            case BrowseNode.UrlEntry u when u.opens() != null ->
                    ScreenStack.of(player).push(library(player, u.opens(), title, false, false));
            // Perl: an audio item — remotetrackinfo with its details
            case BrowseNode.UrlEntry u when u.kind() == UrlKind.AUDIO ->
                    ScreenStack.of(player).push(remoteTrackInfo.screen(player, u, title));
            case DisplayEntry.FavoriteEntry f -> favoriteEntry(player, f, title);
            // Perl fetches a link or a remote playlist as a feed; there is no reading of remote feeds yet
            default -> bump(player);
        }
    }

    /**
     * Perl: the favorites entry as it was when the info menu was made — objectInfoAddFavorite: the favorite is added
     * ($obj->name, type audio, once per URL) and "Saving favorites…" shows (showBriefly with scroll); the entry stays
     * Save to Favorites (the refresh finds no onRefresh in an info menu of the display, seen at the LMS 8.3.0).
     * objectInfoRemoveFavorite: a menu with Cancel and Right to delete, each a message, then back to the info menu.
     * The place of the favorite is looked up when Right deletes, not before: until then another client may change the
     * favorites, and a place found earlier would delete another one.
     */
    private void favoriteEntry(Player player, DisplayEntry.FavoriteEntry f, String title) {
        if (!f.saved() || favorites.find(f.url()).isEmpty()) {
            favorites.add(Playable.audio(f.url(), f.name()));
            message(player, title, translations.text(player.profile(), "FAVORITES_ADDING"),
                    () -> ScreenStack.of(player).refresh());
            return;
        }
        String cancel = translations.text(player.profile(), "FAVORITES_CANCEL");
        String delete = translations.text(player.profile(), "FAVORITES_RIGHT_TO_DELETE");
        ChoiceList<String> question = widgets.choiceList(player, LIST, List.of(cancel, delete))
                .header(() -> title)
                .count()
                .label(answer -> answer)
                .overlay(answer -> Overlay.text(Display.of(player).map(d -> d.symbols("rightarrow")).orElse(null)));
        question.onRight(answer -> {
            if (answer == null) return;
            if (answer.equals(delete)) favorites.find(f.url()).ifPresent(favorites::delete);
            message(player, answer, translations.text(player.profile(), answer.equals(delete) ? "FAVORITES_DELETING"
                    : "FAVORITES_CANCELLING"), () -> {
                ScreenStack.of(player).popRight();
                ScreenStack.of(player).refresh();
            });
        });
        ScreenStack.of(player).push(question);
    }

    /** Perl: XMLBrowser gotOPML, an item with showBriefly — line [title, value], scrolled, then the callback */
    private static void message(Player player, String title, String text, Runnable done) {
        Display display = Display.of(player).orElse(null);
        if (display == null) {
            done.run();
            return;
        }
        display.showBriefly(Lines.builder().line0(title).line1(text).build(),
                Brief.of(Duration.ZERO).withScrollToEnd(true).withDone(done));
    }

    /** Perl: the items action of a browse entry (infoContributors …) */
    private static LibraryRef browsed(DisplayEntry.Browse b) {
        LibraryFilter f = LibraryFilter.NONE;
        return switch (b.target()) {
            case Target.Artist a -> new LibraryRef.Albums(f.withArtist(a.artistId()), null, null);
            case Target.Album a -> new LibraryRef.Tracks(f.withAlbum(a.albumId()), TrackSort.ALBUMTRACK, null);
            case Target.Genre g -> new LibraryRef.Artists(f.withGenres(List.of(g.genreId())), null);
            case Target.Year y -> new LibraryRef.Albums(f.withYear(y.year()), null, null);
        };
    }

    /** Perl: a search item — INPUT.Text with the title, then the list of what it found titled with the words */
    private void search(Player player, LibrarySearch s) {
        String title = menuTexts.render(s.title(), TextForm.of(player.profile()));
        ScreenStack.of(player).push(searchInput(player, () -> title,
                words -> library(player, MyMusic.searched(s.finds(), words), words)));
    }

    /** Perl: playItem — the entry into the queue, the message, and after play Now Playing */
    private void play(Player player, ChoiceList<Row> list, Row row, Source source, Placement placement) {
        if (row == null) {
            bump(player);
            return;
        }
        Optional<LibraryPlays.QueueChange> change;
        if (source != null) {
            List<MenuItem> level = list.items().stream().map(Row::item).toList();
            boolean wholeList = browse.playWholeAlbum(Optional.of(player.id()));
            change = plays.of(source.ref(), source.list(), level, row.item(), placement, wholeList);
        } else if (row.item() instanceof DisplayEntry.Browse b) {
            change = Optional.of(plays.of(b));
        } else if (row.item() instanceof BrowseNode.UrlEntry u && u.kind() != UrlKind.LINK) {
            // Perl: playItem — its URL with its title; a favorite of the library its list (a link has no feed to play
            // yet)
            change = Optional.of(plays.of(u, row.text()));
        } else if (row.item() instanceof DisplayEntry.Folder || row.item() instanceof DisplayEntry.Lazy
                || row.item() instanceof BrowseNode.Folder || row.item() instanceof BrowseNode.Lazy) {
            // Perl: playItem of an item with items — it is opened
            right(player, row, null);
            return;
        } else {
            change = Optional.empty();
        }
        if (change.isEmpty()) {
            bump(player);
            return;
        }

        showPlayAction(player, placement, row.text());
        plays.execute(player, change.get(), placement);
        if (placement == Placement.PLAY && !NowPlaying.NAME.equals(ScreenStack.of(player).mode())) {
            ScreenStack.of(player).push(nowPlaying.screen(player));
        }
    }

    /** Perl: _showPlayAction($client, $action, $title) */
    private void showPlayAction(Player player, Placement placement, String title) {
        Display display = Display.of(player).orElse(null);
        if (display == null) return;
        String line;
        int seconds = 0;
        switch (placement) {
            case END -> line = translations.text(player.profile(), "ADDING_TO_PLAYLIST");
            case NEXT -> line = translations.text(player.profile(), "INSERT_TO_PLAYLIST");
            default -> {
                if (player.playback().map(p -> p.shuffle() != 0).orElse(false)) {
                    line = translations.text(player.profile(), "PLAYING_RANDOMLY_FROM");
                } else {
                    line = translations.text(player.profile(), "NOW_PLAYING") + " ("
                            + translations.text(player.profile(), "CONNECTING_FOR") + ")";
                    seconds = 10;
                }
            }
        }
        display.showBriefly(DisplayParts.ofPhysicalOnly(line, title), seconds * 1000);
    }

    /** Perl: contextMenu — the info action of the entry's feed: its info menu */
    private void info(Player player, Row row, Source source) {
        if (row == null) {
            bump(player);
            return;
        }
        MenuContext context = new MenuContext(player, false);
        Optional<DisplayEntry.Folder> menu = switch (row.item()) {
            case LibraryEntry e -> subject(e.object(), source).flatMap(subject -> infoMenus.menu(context, subject));
            case TrackEntry t -> trackMenu(context, t.trackId());
            case DisplayEntry.Browse b -> infoMenus.menu(context, subject(b.target()));
            default -> Optional.empty();
        };
        menu.ifPresentOrElse(folder -> ScreenStack.of(player).push(menu(player, folder, row.text())),
                () -> bump(player));
    }

    /**
     * The subject of the info menu of a library entry, the albums with the list they were chosen from; none for the
     * entries of all albums, all songs …
     */
    private static Optional<Subject> subject(LibraryObject object, Source source) {
        return switch (object) {
            case LibraryObject.Artist a -> Optional.of(new Subject.Artist(a.id()));
            case LibraryObject.Album a -> Optional.of(new Subject.Album(a.id(), scope(source)));
            case LibraryObject.Genre g -> Optional.of(new Subject.Genre(g.id()));
            case LibraryObject.Year y -> Optional.of(new Subject.Year(y.year()));
            case LibraryObject.Playlist p -> Optional.of(new Subject.Playlist(p.id()));
            case LibraryObject.MusicFolder f -> Optional.of(new Subject.MusicFolder(f.id()));
            case LibraryObject.AllAlbums _, LibraryObject.AllSongs _, LibraryObject.AllSongsFound _ -> Optional.empty();
        };
    }

    /** The subject of the info menu of a link (Perl: the info action of a browse link) */
    private static Subject subject(Target target) {
        return switch (target) {
            case Target.Artist a -> new Subject.Artist(a.artistId());
            case Target.Album a -> new Subject.Album(a.albumId(), DisplayEntry.ListScope.NONE);
            case Target.Genre g -> new Subject.Genre(g.genreId());
            case Target.Year y -> new Subject.Year(y.year());
        };
    }

    /** The info of an entry of the play queue (Perl: Now Playing 'right' — the mode trackinfo with the track) */
    public Optional<Screen> queuedTrackInfo(Player player, int index) {
        return infoMenus.track(new MenuContext(player, false), TrackSubject.queued(index))
                .map(info -> menu(player, info.menu()));
    }

    /** The track info of a track of a list (Perl: the info action — trackinfo items track_id) */
    private void trackInfo(Player player, long trackId, String title) {
        trackMenu(new MenuContext(player, false), trackId).ifPresentOrElse(
                menu -> ScreenStack.of(player).push(menu(player, menu, title)), () -> bump(player));
    }

    private Optional<DisplayEntry.Folder> trackMenu(MenuContext context, long trackId) {
        return infoMenus.track(context, TrackSubject.of(trackId)).map(InfoMenus.TrackMenu::menu);
    }

    /** Perl: the fixedParams of the albums' info action — the artist, genre and year of the list */
    private static DisplayEntry.ListScope scope(Source source) {
        if (source == null) return DisplayEntry.ListScope.NONE;
        return DisplayEntry.ListScope.of(source.list().scope());
    }

    private static void bump(Player player) {
        Display.of(player).ifPresent(Display::bumpRight);
    }
}
