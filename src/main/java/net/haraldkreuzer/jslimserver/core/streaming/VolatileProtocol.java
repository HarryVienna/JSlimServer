package net.haraldkreuzer.jslimserver.core.streaming;

import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * A file that is played but not scanned into the library (Perl: Slim::Player::Protocols::Volatile, tmp://). Neither
 * local nor read over the network. TODO Perl: playing it (Volatile getMetadataFor, open) is not ported.
 */
@Component
public class VolatileProtocol implements ProtocolHandler {

    @Override
    public Set<String> protocols() {
        return Set.of("tmp");
    }

    @Override
    public boolean isRemote() {
        return false;
    }
}
