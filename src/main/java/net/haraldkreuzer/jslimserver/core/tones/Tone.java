package net.haraldkreuzer.jslimserver.core.tones;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The server's own sounds, played as tone://&lt;id&gt; and repeated until they are stopped ({@link ToneProtocol}).
 * Each is an MP3 without tags, the resource tones/&lt;id&gt;.mp3, that starts and ends in silence, so that it joins
 * itself without a click. The id is fixed, as it is what an alarm stores; the name comes from the translations.
 * The offered ones are synthesized, our own work. Unlike Perl: the LMS had the natural sounds of mysqueezebox.com
 * (Slim::Plugin::Sounds), which is gone.
 */
public enum Tone {

    BEEP("beep", "TONE_BEEP", true),
    SINGING_BOWL("singing-bowl", "TONE_SINGING_BOWL", true),
    CHIME("chime", "TONE_CHIME", true),
    GENTLE("gentle", "TONE_GENTLE", true),
    MARIMBA("marimba", "TONE_MARIMBA", true),
    /** The sound of the backup alarm (Perl: Slim::Utils::Alarm _playFallback, html/slim-backup-alarm.mp3), not offered */
    BACKUP("backup", "BACKUP_ALARM", false);

    static final String PROTOCOL = "tone";
    private static final String PREFIX = PROTOCOL + "://";

    private final String id;
    private final String token;
    private final boolean offered;

    Tone(String id, String token, boolean offered) {
        this.id = id;
        this.token = token;
        this.offered = offered;
    }

    /** The sounds a user can choose, in their order */
    public static List<Tone> offered() {
        return Arrays.stream(values()).filter(tone -> tone.offered).toList();
    }

    /** The fixed id: part of the URL and the name of the resource */
    public String id() {
        return id;
    }

    /** The token of its translated name */
    public String token() {
        return token;
    }

    /** tone://&lt;id&gt; */
    public String url() {
        return PREFIX + id;
    }

    /** The classpath resource of its sound */
    String resource() {
        return "tones/" + id + ".mp3";
    }

    /** The sound of a tone:// URL; empty for another URL or an id no sound has */
    public static Optional<Tone> of(String url) {
        if (url == null || !url.startsWith(PREFIX)) return Optional.empty();
        String id = url.substring(PREFIX.length());
        return Arrays.stream(values()).filter(tone -> tone.id.equals(id)).findFirst();
    }
}
