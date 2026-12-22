package net.haraldkreuzer.jslimserver.core.input;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * The digital inputs of the Transporter as URLs, source:aes-ebu … (Perl: Slim::Plugin::DigitalInput::ProtocolHandler):
 * nothing to stream, the player switches its input (overridePlayback).
 */
@Component
public class DigitalInputProtocol implements ProtocolHandler {

    private final DigitalInput digitalInput;

    public DigitalInputProtocol(DigitalInput digitalInput) {
        this.digitalInput = digitalInput;
    }

    @Override
    public Set<String> protocols() {
        return Set.of("source");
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

    /** Perl: DigitalInput::Plugin::valueForSourceName — the value of the input of the URL */
    @Override
    public int inputValue(String url) {
        return DigitalInput.Input.ofUrl(url).map(DigitalInput.Input::value).orElse(0);
    }

    /** Perl: overridePlayback — $client->setDigitalInput($url) */
    @Override
    public boolean overridePlayback(PlayerId playerId, String url, Double fadeIn) {
        digitalInput.switchTo(playerId, inputValue(url));
        return true;
    }
}
