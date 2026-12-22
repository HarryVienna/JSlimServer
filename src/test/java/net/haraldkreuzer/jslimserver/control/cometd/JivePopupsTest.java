package net.haraldkreuzer.jslimserver.control.cometd;

import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The display hash of displaystatus for each popup (Perl: the jive parts of the callers of showBriefly) */
class JivePopupsTest {

    private static Map<String, Object> display(Popup popup) {
        return JivePopups.display(DisplayParts.ofPopup(popup), 1000);
    }

    /** Perl: no jive key — the lines of the first screen (else the centered ones) with the duration */
    @Test
    void withoutAPopupTheLinesWithTheDuration() {
        DisplayParts parts = new DisplayParts();
        parts.line = List.of("Favorites", "Meds");
        assertThat(JivePopups.display(parts, 2000)).isEqualTo(Map.of("text", List.of("Favorites", "Meds"),
                "duration", 2000));

        DisplayParts centered = new DisplayParts();
        centered.center = List.of("Next alarm", "7:00");
        assertThat(JivePopups.display(centered, 0)).isEqualTo(Map.of("text", List.of("Next alarm", "7:00")));
    }

    @Test
    void nothingGoesToTheControllersIsNoDisplay() {
        assertThatThrownBy(() -> display(Popup.NONE)).isInstanceOf(IllegalArgumentException.class);
    }

    /** Perl: jive => [ lines ] — an undefined line empty */
    @Test
    void text() {
        assertThat(display(new Popup.Text(Arrays.asList("Removing from playlist", null))))
                .isEqualTo(Map.of("text", List.of("Removing from playlist", "")));
    }

    @Test
    void popupplay_withTheDurationOnlyIfItHasOne() {
        assertThat(display(new Popup.Play(List.of("Preset 3", "Radio"))))
                .isEqualTo(Map.of("type", "popupplay", "text", List.of("Preset 3", "Radio")));
        assertThat(display(new Popup.Play(List.of("Problem connecting", "x"), Duration.ofSeconds(5))))
                .isEqualTo(Map.of("type", "popupplay", "text", List.of("Problem connecting", "x"), "duration", 5000));
    }

    @Test
    void song() {
        assertThat(display(new Popup.Song(List.of("Buffering 45%", ""), Duration.ofMillis(500))))
                .isEqualTo(Map.of("type", "song", "text", List.of("Buffering 45%", ""), "duration", 500));
    }

    /** Perl: currentSongLines — the icon of the jump, else of the play mode */
    @Test
    void status() {
        assertThat(display(new Popup.Status("Paused", "Meds", PlayerStatus.Mode.PAUSE, null, false)))
                .isEqualTo(Map.of("type", "icon", "text", List.of("Paused", "Meds"), "style", "pause",
                        "play-mode", "pause", "is-remote", 0));
        Map<String, Object> jump = display(new Popup.Status("Playing", null, PlayerStatus.Mode.PLAY,
                Popup.Jump.REW, true));
        assertThat(jump).containsEntry("style", "rew").containsEntry("play-mode", "play")
                .containsEntry("is-remote", 1).containsEntry("text", Arrays.asList("Playing", null));
    }

    @Test
    void repeatAndShuffle() {
        assertThat(display(new Popup.Repeat(PlayerSettings.Repeat.PLAYLIST, "Repeat all")))
                .isEqualTo(Map.of("type", "icon", "style", "repeat2", "text", List.of("", "Repeat all")));
        assertThat(display(new Popup.Shuffle(PlayerSettings.Shuffle.TRACKS, "Shuffle songs")))
                .isEqualTo(Map.of("type", "icon", "style", "shuffle1", "text", List.of("", "Shuffle songs")));
    }

    /** Perl: sleepCommand — an icon for 15, 30, 45, 60, 90 minutes and for cancelled, else the text */
    @Test
    void sleep() {
        assertThat(display(new Popup.Sleep(Duration.ZERO, "")))
                .isEqualTo(Map.of("type", "icon", "style", "sleep_cancel", "text", List.of("")));
        assertThat(display(new Popup.Sleep(Duration.ofMinutes(30), "Sleeping in 30 minutes")))
                .isEqualTo(Map.of("type", "icon", "style", "sleep_30", "text", List.of("30")));
        assertThat(display(new Popup.Sleep(Duration.ofMinutes(20), "Sleeping in 20 minutes")))
                .isEqualTo(Map.of("type", "popupplay", "text", List.of("Sleeping in 20 minutes")));
    }

    @Test
    void lineIn() {
        assertThat(display(new Popup.LineIn())).isEqualTo(Map.of("type", "icon", "style", "lineIn"));
    }

    /** Perl: playlistcontrol — the image through the proxy, the cover without one; Favorites: the icon as it is */
    @Test
    void added() {
        assertThat(display(new Popup.Added("Adding", "Meds", Popup.Badge.PLAYLIST, "1a2b3c4d")))
                .isEqualTo(Map.of("type", "mixed", "text", List.of("Adding", "Meds"), "style", "add",
                        "icon-id", "1a2b3c4d"));
        assertThat(display(new Popup.Added("Adding", "Radio", Popup.Badge.PLAYLIST, "http://x/logo.png")))
                .containsEntry("icon-id", "/imageproxy/http%3A%2F%2Fx%2Flogo.png/image.png");
        assertThat(display(new Popup.Added("Adding", null, Popup.Badge.PLAYLIST, null)))
                .containsEntry("icon-id", "/html/images/cover.png").containsEntry("text", Arrays.asList("Adding", null));

        Map<String, Object> favorite = new HashMap<>();
        favorite.put("type", "mixed");
        favorite.put("text", List.of("Adding to favorites", "Radio"));
        favorite.put("style", "favorite");
        favorite.put("icon", null);
        assertThat(display(new Popup.Added("Adding to favorites", "Radio", Popup.Badge.FAVORITE, null)))
                .isEqualTo(favorite);
    }
}
