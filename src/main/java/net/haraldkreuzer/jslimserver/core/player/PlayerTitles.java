package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.TitleFormatter;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** The title of a track or a stream on a player: in the title format the player has chosen */
@Component
public class PlayerTitles {

    private final PlayerSettingsService settings;
    private final SettingsStore store;
    private final TitleFormatter formatter;
    private final LibraryCatalog catalog;

    public PlayerTitles(PlayerSettingsService settings, SettingsStore store, TitleFormatter formatter,
                        LibraryCatalog catalog) {
        this.settings = settings;
        this.store = store;
        this.formatter = formatter;
        this.catalog = catalog;
    }

    /** The library track with this id on a player; empty if there is none or its format leaves no text */
    public Optional<String> standardTitle(PlayerId player, long trackId) {
        return catalog.track(trackId).map(track -> standardTitle(player, track)).filter(title -> !title.isEmpty());
    }

    /** Perl: Slim::Music::Info::standardTitle($client, $track) */
    public String standardTitle(PlayerId player, Track track) {
        return formatter.standardTitle(track, format(player));
    }

    /**
     * Perl: standardTitle($client, undef, $meta) — what plays on a stream; empty if the stream does not tell anything
     * the format names
     */
    public Optional<String> streamTitle(PlayerId player, RemoteMetadata metadata) {
        String format = format(player);
        String title = formatter.format(metadata, format == null || format.isEmpty() ? "TITLE" : format);
        return Optional.of(title).filter(text -> !text.isEmpty());
    }

    /** Perl: standardTitleFormat($client) — null if the player has chosen none */
    private String format(PlayerId player) {
        return settings.get(PlayerSettings.AREA, player).display().titleFormats()
                .format(store.get(ServerSettings.AREA).text().titleFormats());
    }
}
