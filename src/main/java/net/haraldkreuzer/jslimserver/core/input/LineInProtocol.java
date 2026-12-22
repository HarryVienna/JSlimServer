package net.haraldkreuzer.jslimserver.core.input;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * The line in of the Boom as a URL, linein:1 (Perl: Slim::Plugin::LineIn::ProtocolHandler): nothing to stream, the
 * player switches its input (overridePlayback).
 */
@Component
public class LineInProtocol implements ProtocolHandler {

    /** Perl: $line_in->{url} */
    public static final String URL = "linein:1";

    private final LineIn lineIn;

    public LineInProtocol(LineIn lineIn) {
        this.lineIn = lineIn;
    }

    @Override
    public Set<String> protocols() {
        return Set.of("linein");
    }

    /** Perl: isRemote 0 */
    @Override
    public boolean isRemote() {
        return false;
    }

    /** Perl: contentType 'src' */
    @Override
    public boolean isInput() {
        return true;
    }

    /** Perl: LineIn::Plugin::valueForSourceName — linein:1 is the line in (1) */
    @Override
    public int inputValue(String url) {
        return URL.equals(url) ? 1 : 0;
    }

    /** Perl: overridePlayback — $client->setLineIn($url) */
    @Override
    public boolean overridePlayback(PlayerId playerId, String url, Double fadeIn) {
        lineIn.switchTo(playerId, inputValue(url));
        return true;
    }
}
