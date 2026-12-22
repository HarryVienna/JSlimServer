package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.Optional;

/**
 * A favorite: an entry with a URL, or a folder of favorites (Perl: an outline of favorites.opml — text, URL, type,
 * icon, parser, or text and outline).
 *
 * @param title  what it shows
 * @param url    the URL of an entry; none for a folder
 * @param kind   what the URL is; none for a folder
 * @param image  an image the entry brought along (a station's logo); none: the renderer finds one
 * @param parser how to read the entry's remote playlist (Perl: parser, a module name the radio directory gave)
 * @param items  the favorites of a folder
 */
public record Favorite(@NotNull String title, Optional<String> url, Optional<UrlKind> kind,
                       Optional<String> image, Optional<String> parser, List<@Valid Favorite> items) {

    public Favorite {
        items = List.copyOf(items);
    }

    /** An entry */
    public static Favorite entry(String title, String url, UrlKind kind, Optional<String> image,
                                 Optional<String> parser) {
        return new Favorite(title, Optional.of(url), Optional.of(kind), image, parser, List.of());
    }

    /** An empty folder (Perl: addlevel) */
    public static Favorite folder(String title) {
        return new Favorite(title, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), List.of());
    }

    public boolean isFolder() {
        return url.isEmpty();
    }

    @AssertTrue(message = "SETTINGS_ERROR_FAVORITE_ENTRY_OR_FOLDER")
    boolean isEntryOrFolder() {
        return url.isPresent() ? kind.isPresent() && items.isEmpty() : kind.isEmpty();
    }

    public Favorite withTitle(String newTitle) {
        return new Favorite(newTitle, url, kind, image, parser, items);
    }

    public Favorite withImage(String newImage) {
        return new Favorite(title, url, kind, Optional.of(newImage), parser, items);
    }

    public Favorite withItems(List<Favorite> newItems) {
        return new Favorite(title, url, kind, image, parser, newItems);
    }
}
