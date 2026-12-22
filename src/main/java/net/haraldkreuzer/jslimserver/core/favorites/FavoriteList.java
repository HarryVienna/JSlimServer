package net.haraldkreuzer.jslimserver.core.favorites;

import jakarta.validation.Valid;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.util.List;

/**
 * The favorites as they are stored, in prefs/favorites.yaml (Perl: prefs/favorites.opml). Its title is not stored:
 * it is the translated FAVORITES of whoever shows it.
 *
 * @param items the top level
 */
public record FavoriteList(List<@Valid Favorite> items) {

    public static final SettingsArea.Global<FavoriteList> AREA =
            new SettingsArea.Global<>("favorites", FavoriteList.class, new FavoriteList(List.of()));

    public FavoriteList {
        items = List.copyOf(items);
    }
}
