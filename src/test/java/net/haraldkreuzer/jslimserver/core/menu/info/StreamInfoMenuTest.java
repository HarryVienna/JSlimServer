package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Detail;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Folder;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The information on a stream (Perl: Slim::Menu::TrackInfo for a RemoteTrack) */
class StreamInfoMenuTest {

    private final PlayerQueries queries = mock(PlayerQueries.class);
    private final StreamInfoMenu menu = new StreamInfoMenu(new PlayQueueEntries(queries),
            new BitrateEntry(queries, TestTexts.TRANSLATIONS));
    private final RemoteTracks remoteTracks = new RemoteTracks();

    private Folder menu(RemoteTrack track, RemoteMetadata metadata) {
        return menu.menu(new MenuContext(null, false), new StreamInfoMenu.About(track, "My Station", metadata,
                OptionalInt.empty()));
    }

    @Test
    void whatTheStreamTells() {
        // LMS 8.3.0: Artist, More Info (File Format, Bitrate, URL), Title
        RemoteTrack track = remoteTracks.updateOrCreate("http://radio.example/l%C3%BCve.mp3");
        track.setContentType("mp3");

        Folder info = menu(track, new RemoteMetadata("Portishead", "Roads", null, "logo.png", "MP3 Radio", 128_000));

        assertThat(info.title()).isEqualTo(MenuText.text("My Station"));
        assertThat(info.items()).extracting(DisplayEntry::title).containsExactly(MenuText.text("Portishead"),
                MenuText.token("MOREINFO"), MenuText.text("Roads"));
        assertThat(((Folder) info.items().get(1)).items()).containsExactly(
                new Detail("TYPE", MenuText.tokenOr("MP3", "mp3")),
                new Detail("BITRATE", MenuText.text("128kbps CBR")),
                new Detail("URL", MenuText.text("http://radio.example/lüve.mp3")));
    }

    @Test
    void anInputOfThePlayerHasOnlyItsTypeAndUrl() {
        List<DisplayEntry> items = menu(remoteTracks.updateOrCreate("linein:1"), null).items();

        assertThat(items).singleElement().isInstanceOfSatisfying(Folder.class, more -> assertThat(more.items())
                .containsExactly(new Detail("TYPE", MenuText.tokenOr("UNK", "unk")),
                        new Detail("URL", MenuText.text("linein:1"))));
    }
}
