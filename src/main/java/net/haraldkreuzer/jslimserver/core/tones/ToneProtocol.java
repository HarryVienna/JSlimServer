package net.haraldkreuzer.jslimserver.core.tones;

import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import net.haraldkreuzer.jslimserver.core.streaming.SourceException;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Plays the server's own sounds ({@link Tone}): tone://&lt;id&gt; opens the resource of the sound and repeats it
 * endlessly. Unlike Perl: the LMS played its sounds as loop://&lt;server&gt;:&lt;port&gt;/… (Slim::Plugin::Sounds::
 * ProtocolHandler) and fetched them from itself over HTTP; here the URL has no address and the server reads the
 * resource. The bitrate is unknown (0), as it was for loop://: the sound lies in memory and goes to the player as it
 * is, nothing needs it; Perl's fixed "128k CBR" was a guess.
 */
@Component
public class ToneProtocol implements ProtocolHandler {

    /** The icon of the sounds (Perl: the icon of the Sounds plugin) */
    private static final String ICON = "html/images/sounds.png";

    @Override
    public Set<String> protocols() {
        return Set.of(Tone.PROTOCOL);
    }

    /** A stream the server sends the player, not a file of the library */
    @Override
    public boolean isRemote() {
        return true;
    }

    @Override
    public boolean shouldLoop() {
        return true;
    }

    @Override
    public Optional<RemoteStream> openStream(String url, Consumer<String> titleListener) throws SourceException {
        Tone tone = Tone.of(url).orElseThrow(() -> new SourceException("PROBLEM_OPENING", "no such sound: " + url));
        InputStream audio = Tone.class.getClassLoader().getResourceAsStream(tone.resource());
        if (audio == null) throw new SourceException("PROBLEM_OPENING", "missing resource " + tone.resource());
        return Optional.of(new RemoteStream(url, "audio/mpeg", 0, null, audio));
    }

    @Override
    public Optional<String> icon() {
        return Optional.of(ICON);
    }

    /** The icon and the type; no title (the entry shows its own), no bitrate (unknown) */
    @Override
    public Optional<RemoteMetadata> metadata(RemoteMetadata.Source source) {
        return Optional.of(new RemoteMetadata(null, null, null, ICON, "MP3", null));
    }
}
