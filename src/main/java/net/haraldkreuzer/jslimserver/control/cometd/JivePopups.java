package net.haraldkreuzer.jslimserver.control.cometd;

import net.haraldkreuzer.jslimserver.control.dispatch.ImageProxy;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Perl displaystatusQuery, the jive format: the display hash SqueezePlay gets for a brief message — from its popup
 * (Perl: $parts->{jive}, built by the callers of showBriefly), else from its lines.
 */
final class JivePopups {

    /** The sleep times SqueezePlay has an icon for (its skins: icon_popup_sleep_15 …); Perl: sleepCommand */
    private static final Set<Long> SLEEP_ICONS = Set.of(15L, 30L, 45L, 60L, 90L);
    /** Perl: the image of a popup about entries added to the playlist without one */
    private static final String COVER = "/html/images/cover.png";

    private JivePopups() {
    }

    /**
     * The display hash of the message; not for {@link Popup#NONE}, which the subscribers filter out before
     * (Perl displaystatusQuery_filter)
     */
    static Map<String, Object> display(DisplayParts parts, int durationMs) {
        Map<String, Object> display = new LinkedHashMap<>();
        switch (parts.popup) {
            case Popup.FromLines ignored -> {
                // Perl: { text => $screen1->{line} || $screen1->{center} } (undef for a message on screen 2 only),
                // with the duration if there is one. Unlike Perl: always milliseconds, as
                // SqueezePlay reads it; the LMS sends the seconds for a player with a display (a 2 ms popup)
                display.put("text", parts.line != null ? parts.line : parts.center);
                if (durationMs > 0) display.put("duration", durationMs);
            }
            case Popup.None ignored -> throw new IllegalArgumentException("nothing goes to the controllers");
            case Popup.Text text -> display.put("text", lines(text.lines()));
            case Popup.Play play -> {
                display.put("type", "popupplay");
                display.put("text", lines(play.lines()));
                duration(display, play.duration());
            }
            case Popup.Song song -> {
                display.put("type", "song");
                display.put("text", lines(song.lines()));
                duration(display, song.duration());
            }
            case Popup.Status status -> {
                // Perl: currentSongLines — the icon of the jump (jiveIconStyle), else of the play mode
                String mode = status.mode().name().toLowerCase(Locale.ROOT);
                display.put("type", "icon");
                display.put("text", Arrays.asList(status.status(), status.title()));
                display.put("style", status.jump() != null ? status.jump().name().toLowerCase(Locale.ROOT) : mode);
                display.put("play-mode", mode);
                display.put("is-remote", status.remote() ? 1 : 0);
            }
            case Popup.Repeat repeat -> icon(display, "repeat" + repeat.mode().ordinal(), List.of("", repeat.line()));
            case Popup.Shuffle shuffle ->
                    icon(display, "shuffle" + shuffle.mode().ordinal(), List.of("", shuffle.line()));
            case Popup.Sleep sleep -> sleep(display, sleep);
            case Popup.LineIn ignored -> icon(display, "lineIn", null);
            case Popup.Added added -> {
                display.put("type", "mixed");
                display.put("text", Arrays.asList(added.line(), added.subline()));
                switch (added.badge()) {
                    // Perl: playlistcontrol, XMLBrowser _addingToPlaylist — the image through the proxy, else the cover
                    case PLAYLIST -> {
                        display.put("style", "add");
                        display.put("icon-id", added.image() != null ? ImageProxy.proxiedImage(added.image()) : COVER);
                    }
                    // Perl: Favorites cliAdd — the icon as it is
                    case FAVORITE -> {
                        display.put("style", "favorite");
                        display.put("icon", added.image());
                    }
                }
            }
        }
        return display;
    }

    /**
     * Perl: sleepCommand — an icon for the times SqueezePlay has one for (the minutes as text, a string like Perl's),
     * else the time as text
     */
    private static void sleep(Map<String, Object> display, Popup.Sleep sleep) {
        long minutes = sleep.remaining().toMinutes();
        if (sleep.remaining().isZero()) {
            icon(display, "sleep_cancel", List.of(""));
        } else if (SLEEP_ICONS.contains(minutes)) {
            icon(display, "sleep_" + minutes, List.of(String.valueOf(minutes)));
        } else {
            display.put("type", "popupplay");
            display.put("text", List.of(sleep.text()));
        }
    }

    private static void icon(Map<String, Object> display, String style, List<?> text) {
        display.put("type", "icon");
        display.put("style", style);
        if (text != null) display.put("text", text);
    }

    private static void duration(Map<String, Object> display, Duration duration) {
        if (!duration.isZero()) display.put("duration", (int) duration.toMillis());
    }

    /** Perl: a list of lines as it is — an undefined line goes as an empty one */
    private static List<String> lines(List<String> lines) {
        List<String> text = new ArrayList<>();
        lines.forEach(line -> text.add(line != null ? line : ""));
        return text;
    }
}
