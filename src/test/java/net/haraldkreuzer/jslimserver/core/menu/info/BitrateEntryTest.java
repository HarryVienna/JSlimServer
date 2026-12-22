package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Detail;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.playback.StreamFormat;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The bitrate in an info menu (Perl: Slim::Menu::TrackInfo infoBitrate) */
class BitrateEntryTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:04");
    private static final String URL = "file:///meds.wav";

    private final PlayerQueries queries = mock(PlayerQueries.class);
    private final Player player = mock(Player.class);
    private final BitrateEntry entry = new BitrateEntry(queries, TestTexts.TRANSLATIONS);

    @Test
    void theOneOfTheSource_withWhatThePlayerGetsIfItIsConverted() {
        when(player.id()).thenReturn(ID);
        MenuContext context = new MenuContext(player, true);
        Detail source = new Detail("BITRATE", MenuText.text("1411kbps CBR"));
        when(queries.conversion(ID, URL)).thenReturn(Optional.empty());
        assertThat(entry.of(context, URL, 1_411_200, null)).containsExactly(source);

        when(queries.conversion(ID, URL)).thenReturn(Optional.of(
                new Song.Conversion(new StreamFormat("mp3", null, null, null, null, null), 128_000)));
        // "1411kbps CBR (Converted to 128kbps MP3)"
        assertThat(entry.of(context, URL, 1_411_200, null)).containsExactly(new Detail("BITRATE",
                MenuText.join(MenuText.text("1411kbps CBR ("), MenuText.token("CONVERTED_TO"), MenuText.text(" 128"),
                        MenuText.token("KBPS"), MenuText.text(" "), MenuText.tokenOr("MP3", "mp3"), MenuText.text(")"))));

        // another player, or none: the source
        assertThat(entry.of(new MenuContext(null, true), URL, 1_411_200, null)).containsExactly(source);
        // not known
        assertThat(entry.of(context, URL, null, null)).isEmpty();
    }
}
