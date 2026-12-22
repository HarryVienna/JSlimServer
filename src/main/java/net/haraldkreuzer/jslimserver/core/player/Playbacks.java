package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.playback.PlayerDevice;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.playback.SongSources;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Gives each player its {@link Playback} at its first HELO, on its stream device */
@Component
public class Playbacks {

    private final PlayerSettingsService settings;
    private final SettingsStore store;
    private final LibraryCatalog catalog;
    private final RemoteTitles remoteTitles;
    private final PlayerTitles titles;
    private final SongSources songSources;
    private final PlayerMailboxes mailboxes;
    private final ApplicationEventPublisher events;
    private final PlayerControl control;
    private final ObjectProvider<ShuffleInhibitor> shuffleInhibitors;

    public Playbacks(PlayerSettingsService settings, SettingsStore store, LibraryCatalog catalog, PlayerTitles titles,
                     RemoteTitles remoteTitles, SongSources songSources, PlayerMailboxes mailboxes,
                     ApplicationEventPublisher events, PlayerControl control,
                     ObjectProvider<ShuffleInhibitor> shuffleInhibitors) {
        this.shuffleInhibitors = shuffleInhibitors;
        this.settings = settings;
        this.store = store;
        this.catalog = catalog;
        this.remoteTitles = remoteTitles;
        this.titles = titles;
        this.songSources = songSources;
        this.mailboxes = mailboxes;
        this.events = events;
        this.control = control;
    }

    /** The player's playback on its device, made once and kept over reconnects; in the player's mailbox */
    public Playback attach(Player player, PlayerDevice<Song> device) {
        if (player.playback().isEmpty()) {
            PlayerId id = player.id();
            player.playback(new Playback(id, device, settings, store, catalog::tracksByIds, titles,
                    remoteTitles, songSources, mailboxes, events::publishEvent,
                    (index, noPlay) -> control.execute(id,new PlayerCommand.Jump(index, false, noPlay)),
                    () -> shuffleInhibitors.stream().anyMatch(inhibitor -> inhibitor.inhibitsShuffle(id))));
        }
        return player.playback().orElseThrow();
    }
}
