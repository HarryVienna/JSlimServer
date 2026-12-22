package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.favorites.Favorite;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritePath;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryPlays;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Overlay;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * The details of an entry with a URL on a player with a display (Perl: Slim::Buttons::RemoteTrackInfo): its title and
 * URL, first an entry that saves it as a favorite or removes it, with a question before (Perl: the mode
 * favorites.delete of Slim::Plugin::Favorites::Plugin, Bug 6177). Play and add play its URL.
 */
@Component
public class RemoteTrackInfo {

    private static final String LIST = "INPUT.Choice";

    /** A line of the details: the favorite entry, or a text */
    private sealed interface Line {
        record Favorite() implements Line {
        }

        record Text(String text) implements Line {
        }
    }

    /** An answer of the question before removing */
    private enum Answer { CANCEL, DELETE }

    private final Widgets widgets;
    private final Favorites favorites;
    private final LibraryPlays plays;
    private final PlayerControl control;
    private final Translations translations;

    public RemoteTrackInfo(Widgets widgets, Favorites favorites, LibraryPlays plays, PlayerControl control,
                           Translations translations) {
        this.widgets = widgets;
        this.favorites = favorites;
        this.plays = plays;
        this.control = control;
        this.translations = translations;
    }

    /** Perl: remotetrackinfo setMode — the screen of the entry, titled with its title */
    public Screen screen(Player player, BrowseNode.UrlEntry entry, String title) {
        String url = entry.url();
        // Perl: the url, title and icon of the mode — what favorites_add and the favorite entry save
        Playable playable = Playable.audio(url, title, Optional.ofNullable(entry.image()).map(Image::path));
        List<Line> lines = List.of(new Line.Favorite(),
                new Line.Text(translations.text(player.profile(), "TITLE") + ": " + title),
                new Line.Text(translations.text(player.profile(), "URL") + ": " + url));
        ChoiceList<Line> list = widgets.choiceList(player, LIST, lines)
                .header(() -> title)
                .count()
                .label(line -> switch (line) {
                    // Perl: the name of the entry asks the favorites each time it is shown
                    case Line.Favorite f -> translations.text(player.profile(), favorites.find(url).isPresent()
                            ? "FAVORITES_REMOVE" : "FAVORITES_SAVE");
                    case Line.Text t -> t.text();
                })
                .overlay(line -> line instanceof Line.Favorite ? arrow(player) : Overlay.NONE)
                .playable(line -> Optional.of(playable));
        list.onRight(line -> {
            if (line instanceof Line.Favorite) favorite(player, playable);
            else Display.of(player).ifPresent(Display::bumpRight);
        });
        list.onPlay((line, arg) -> play(player, entry, title, Placement.PLAY));
        list.onAdd((line, arg) -> play(player, entry, title, Placement.END));
        return list;
    }

    /** Perl: onRight of the favorite entry — save it, or ask before removing it */
    private void favorite(Player player, Playable playable) {
        Optional<FavoritePath> index = favorites.find(playable.url());
        if (index.isPresent()) {
            String savedTitle = favorites.at(index.get()).map(Favorite::title).orElse(playable.title());
            ScreenStack.of(player).push(confirmDelete(player, index.get(), savedTitle, 2));
        } else {
            // Perl: $favorites->add($url, $title, undef, undef, undef, $icon) — the type is audio
            FavoritePath path = favorites.add(playable);
            String savedTitle = favorites.at(path).map(Favorite::title).orElse(playable.title());
            brief(player, translations.text(player.profile(), "FAVORITES_ADDING"), savedTitle, null);
            ScreenStack.of(player).refresh();
        }
    }

    /**
     * Perl: Slim::Plugin::Favorites::Plugin deleteMode — Cancel, or Right to delete: the favorite goes, and after the
     * message the screens of depth levels close
     */
    Screen confirmDelete(Player player, FavoritePath index, String title, int depth) {
        ChoiceList<Answer> list = widgets.choiceList(player, LIST, List.of(Answer.CANCEL, Answer.DELETE))
                .header(() -> translations.text(player.profile(), "FAVORITES_REMOVE"))
                .label(answer -> translations.text(player.profile(), answer == Answer.CANCEL ? "FAVORITES_CANCEL"
                        : "FAVORITES_RIGHT_TO_DELETE"))
                .overlay(answer -> arrow(player));
        list.onRight(answer -> {
            if (answer == Answer.CANCEL) {
                ScreenStack.of(player).popRight();
                return;
            }
            favorites.delete(index);
            brief(player, translations.text(player.profile(), "FAVORITES_DELETING"), title, () -> {
                // Pop back until we're out of Favorites
                for (int i = 0; i < depth; i++) ScreenStack.of(player).popRight();
                ScreenStack.of(player).refresh();
            });
        });
        return list;
    }

    /** Perl: onPlay / onAdd — playlist play|add of its URL */
    private void play(Player player, BrowseNode.UrlEntry entry, String title, Placement placement) {
        plays.execute(player, plays.of(entry, title), placement);
    }

    private static Overlay arrow(Player player) {
        return Overlay.text(Display.of(player).map(d -> d.symbols("rightarrow")).orElse(null));
    }

    /** Perl: showBriefly({line => [$line0, $line1]}) — one second (Perl: $duration || 1), then the callback */
    private static void brief(Player player, String line0, String line1, Runnable done) {
        Display.of(player).ifPresent(display -> {
            Lines lines = Lines.builder().line0(line0).line1(line1).build();
            display.showBriefly(lines, Brief.of(Duration.ZERO).withDone(done));
        });
    }
}
