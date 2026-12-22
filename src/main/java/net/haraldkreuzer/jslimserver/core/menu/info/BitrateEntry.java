package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.BitRates;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Detail;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The bitrate in the info of a track or a stream (Perl: Slim::Menu::TrackInfo infoBitrate): the one of the source, and
 * what the player of the menu gets if it is converted for it: "1411kbps CBR (Converted to 320kbps MP3)". None if the
 * bitrate of the source is not known.
 */
@Component
public class BitrateEntry {

    private final PlayerQueries playerQueries;
    private final Translations translations;

    public BitrateEntry(PlayerQueries playerQueries, Translations translations) {
        this.playerQueries = playerQueries;
        this.translations = translations;
    }

    List<DisplayEntry> of(MenuContext context, String url, Number bitrate, String vbrScale) {
        return BitRates.pretty(bitrate, vbrScale, translations)
                .map(source -> List.<DisplayEntry>of(new Detail("BITRATE", conversion(context, url)
                        .map(conversion -> with(source, conversion)).orElseGet(() -> MenuText.text(source)))))
                .orElse(List.of());
    }

    private Optional<Song.Conversion> conversion(MenuContext context, String url) {
        return context.player() != null ? playerQueries.conversion(context.player().id(), url) : Optional.empty();
    }

    private static MenuText with(String source, Song.Conversion conversion) {
        String format = conversion.format().contentType();
        return MenuText.join(MenuText.text(source + " ("), MenuText.token("CONVERTED_TO"),
                MenuText.text(" " + conversion.bitrate() / 1000), MenuText.token("KBPS"), MenuText.text(" "),
                MenuText.tokenOr(format.toUpperCase(Locale.ROOT), format), MenuText.text(")"));
    }
}
