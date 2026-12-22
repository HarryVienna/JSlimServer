package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.randommix.MixType;
import net.haraldkreuzer.jslimserver.core.randommix.RandomMix;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Overlay;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Random Mix on a player's display (Perl: Slim::Plugin::RandomPlay::Plugin setMode, getDisplayText, getOverlay,
 * handlePlayOrAdd, getGenreOverlay, toggleGenreState — a part of the core here): the four mixes, the genre filter and,
 * while a mix goes on, the entry that ends it. Play starts a mix, add adds its tracks to the queue; right on the genre
 * filter opens the genres with their boxes.
 */
@Component
public class RandomMixMenu {

    /** The name the button maps know the screens by */
    private static final String CHOICE = "INPUT.Choice";

    /** The entries of the list (Perl: listRef track album contributor year genreFilter, disable while a mix goes on) */
    sealed interface Entry {
        record Mix(MixType type) implements Entry {}

        record GenreFilter() implements Entry {}

        record Disable() implements Entry {}
    }

    /** The entries of the genre filter (Perl: the select all item, then the genres) */
    sealed interface GenreEntry {
        record SelectAll() implements GenreEntry {}

        record Genre(String name) implements GenreEntry {}
    }

    /** The id the list remembers an entry by */
    private static String id(Entry entry) {
        return switch (entry) {
            case Entry.Mix mix -> mix.type().name();
            case Entry.GenreFilter filter -> "genreFilter";
            case Entry.Disable disable -> "disable";
        };
    }

    /** The id the genre filter remembers an entry by: the genre's name, select all apart from any name */
    private static String id(GenreEntry entry) {
        return switch (entry) {
            case GenreEntry.SelectAll all -> "all";
            case GenreEntry.Genre genre -> "genre:" + genre.name();
        };
    }

    /** Perl: the order of listRef */
    private static final List<MixType> ORDER = List.of(MixType.TRACK, MixType.ALBUM, MixType.CONTRIBUTOR, MixType.YEAR);

    private final Widgets widgets;
    private final RandomMix randomMix;
    private final Translations translations;

    public RandomMixMenu(Widgets widgets, RandomMix randomMix, Translations translations) {
        this.widgets = widgets;
        this.randomMix = randomMix;
        this.translations = translations;
    }

    /** Perl: setMode — INPUT.Choice with the header Random Mix and the count, modeName RandomPlay */
    public Screen screen(Player player) {
        ChoiceList<Entry> list = widgets.choiceList(player, CHOICE, entries(player))
                .header(() -> translations.text(player.profile(), "RANDOMMIX"))
                .count()
                .label(entry -> label(player, entry))
                .overlay(entry -> overlay(player, entry))
                .remember("RandomPlay", RandomMixMenu::id);
        list.onPlay((entry, arg) -> playOrAdd(player, list, entry, false));
        list.onAdd((entry, arg) -> playOrAdd(player, list, entry, true));
        list.onRight(entry -> right(player, list, entry));
        return list;
    }

    /** Perl: listRef — the mixes and the genre filter, the disable entry only while a mix goes on */
    private List<Entry> entries(Player player) {
        List<Entry> entries = new ArrayList<>();
        ORDER.forEach(type -> entries.add(new Entry.Mix(type)));
        entries.add(new Entry.GenreFilter());
        if (randomMix.active(player.id()).isPresent()) entries.add(new Entry.Disable());
        return entries;
    }

    /** Perl: getDisplayText — the playing mix shows that it plays; the disable entry names the mix it ends */
    private String label(Player player, Entry entry) {
        Optional<MixType> active = randomMix.active(player.id());
        return switch (entry) {
            case Entry.Mix mix -> translations.text(player.profile(), active.equals(Optional.of(mix.type()))
                    ? mix.type().token() + "_PLAYING" : mix.type().token());
            case Entry.GenreFilter g -> translations.text(player.profile(), "RANDOMMIX_GENRE_FILTER");
            case Entry.Disable d -> active.map(type -> translations.text(player.profile(), "RANDOMMIX_PRESS_RIGHT")
                    + " "
                    + translations.text(player.profile(), type.token()
                            + "_DISABLE")).orElseGet(() -> translations.text(player.profile(), "RANDOMMIX_DISABLE"));
        };
    }

    /** Perl: getOverlay — the arrow by the genre filter, the note by the mixes, nothing by disable */
    private static Overlay overlay(Player player, Entry entry) {
        String symbol = switch (entry) {
            case Entry.Mix m -> "notesymbol";
            case Entry.GenreFilter g -> "rightarrow";
            case Entry.Disable d -> null;
        };
        return symbol == null ? Overlay.NONE
                : Overlay.text(Display.of(player).map(display -> display.symbols(symbol)).orElse(null));
    }

    /**
     * Perl: handlePlayOrAdd — a mix starts (play) or adds its tracks (add) with the genres of the setting
     * (clearClientGenres); disable ends the mix; the list gains or loses its disable entry
     */
    private void playOrAdd(Player player, ChoiceList<Entry> list, Entry entry, boolean add) {
        switch (entry) {
            case Entry.Mix mix -> {
                if (add) randomMix.add(player.id(), mix.type());
                else randomMix.start(player.id(), mix.type(), null, null);
            }
            case Entry.Disable d -> randomMix.stop(player.id());
            case Entry.GenreFilter g -> {
                return;
            }
        }
        list.items(entries(player));
        list.redraw();
    }

    /** Perl: onRight — the genre filter opens, disable ends the mix, a mix bumps */
    private void right(Player player, ChoiceList<Entry> list, Entry entry) {
        switch (entry) {
            case Entry.GenreFilter g -> ScreenStack.of(player).push(genres(player));
            case Entry.Disable d -> playOrAdd(player, list, entry, false);
            case Entry.Mix m -> Display.of(player).ifPresent(Display::bumpRight);
        }
    }

    /**
     * Perl: the mode RandomPlayGenreFilter — select all, then the genres of the library, each with its box; right
     * switches it (toggleGenreState)
     */
    private Screen genres(Player player) {
        List<GenreEntry> entries = new ArrayList<>();
        entries.add(new GenreEntry.SelectAll());
        randomMix.genres().keySet().forEach(name -> entries.add(new GenreEntry.Genre(name)));
        ChoiceList<GenreEntry> list = widgets.choiceList(player, CHOICE, entries)
                .header(() -> translations.text(player.profile(), "RANDOMMIX_GENRE_FILTER"))
                .count()
                .label(entry -> switch (entry) {
                    case GenreEntry.SelectAll a -> translations.text(player.profile(), "RANDOMMIX_SELECT_ALL");
                    case GenreEntry.Genre genre -> genre.name();
                })
                .overlay(entry -> Overlay.checkbox(included(entry)))
                .remember("RandomPlayGenreFilter", RandomMixMenu::id);
        list.onRight(entry -> {
            switch (entry) {
                // Perl: select all switches every genre to the opposite of its own box
                case GenreEntry.SelectAll a -> randomMix.chooseAllGenres(!included(entry));
                case GenreEntry.Genre genre -> randomMix.chooseGenre(genre.name(), !included(entry));
            }
            list.redraw();
        });
        return list;
    }

    /** Perl: getGenreOverlay — a genre's box; select all is ticked when every genre is in */
    private boolean included(GenreEntry entry) {
        Map<String, Boolean> genres = randomMix.genres();
        return switch (entry) {
            case GenreEntry.SelectAll a -> genres.values().stream().allMatch(Boolean::booleanValue);
            case GenreEntry.Genre genre -> genres.getOrDefault(genre.name(), false);
        };
    }
}
