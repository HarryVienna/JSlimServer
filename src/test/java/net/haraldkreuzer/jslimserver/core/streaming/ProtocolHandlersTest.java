package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.TestProtocols;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Perl: Slim::Player::ProtocolHandlers, Slim::Music::Info isURL / isRemoteURL and the handlers' isRemote. */
class ProtocolHandlersTest {

    private static final ProtocolHandlers HANDLERS = TestProtocols.HANDLERS;

    @Test
    void protocolOfAUrl() {
        assertThat(ProtocolHandlers.protocol("HTTPS://liveradio.swr.de/x.mp3")).isEqualTo("https");
        assertThat(ProtocolHandlers.protocol("/music/a.flac")).isNull();
    }

    @Test
    void handlerByProtocol() {
        assertThat(HANDLERS.handlerFor("file:///music/a.flac")).containsInstanceOf(FileProtocol.class);
        assertThat(HANDLERS.handlerFor("HTTP://x/y.mp3")).containsInstanceOf(HttpProtocol.class);
        assertThat(HANDLERS.handlerFor("https://x/y.mp3")).containsInstanceOf(HttpProtocol.class);
        assertThat(HANDLERS.handlerFor("tmp:///music/a.flac")).containsInstanceOf(VolatileProtocol.class);
        assertThat(HANDLERS.handlerFor("spotify:track:1")).isEmpty();
        assertThat(HANDLERS.handlerFor("/music/a.flac")).isEmpty();
        assertThat(HANDLERS.handlerFor(null)).isEmpty();
    }

    @Test
    void isUrl() {
        assertThat(HANDLERS.isURL("file:///music/a.flac")).isTrue();
        assertThat(HANDLERS.isURL("db:album.title=x")).isFalse();     // local in Perl, but no handler
        assertThat(HANDLERS.isURL("spotify:track:1")).isFalse();
        assertThat(HANDLERS.isURL("")).isFalse();
    }

    @Test
    void remoteUrlIsEveryHandlerThatIsNotLocal() {
        assertThat(HANDLERS.isRemoteURL("http://x/y.mp3")).isTrue();
        assertThat(HANDLERS.isRemoteURL("tmp:///music/a.flac")).isTrue();    // Volatile: not in %localHandlers
        assertThat(HANDLERS.isRemoteURL("file:///music/a.flac")).isFalse();
        assertThat(HANDLERS.isRemoteURL("spotify:track:1")).isFalse();
    }

    @Test
    void remoteIsWhatTheServerReadsOverTheNetwork() {
        assertThat(HANDLERS.isRemote("http://x/y.mp3")).isTrue();
        assertThat(HANDLERS.isRemote("https://x/y.mp3")).isTrue();
        assertThat(HANDLERS.isRemote("file:///music/a.flac")).isFalse();
        assertThat(HANDLERS.isRemote("tmp:///music/a.flac")).isFalse();
    }

    @Test
    void aSoundOfTheServerRepeats_aStationDoesNot() {
        // Perl: $handler->shouldLoop — the Sounds handler (loop://); here the server's own sounds (tone://)
        ProtocolHandler tone = HANDLERS.handlerFor("tone://beep").orElseThrow();
        assertThat(tone.isRemote()).isTrue();
        assertThat(tone.shouldLoop()).isTrue();
        assertThat(HANDLERS.handlerFor("http://x/y.mp3").orElseThrow().shouldLoop()).isFalse();
        assertThat(HANDLERS.handlerFor("loop://192.168.0.10:9000/html/slim-backup-alarm.mp3")).isEmpty();
    }

    @Test
    void aProtocolHasOneHandler() {
        ProtocolHandler second = new ProtocolHandler() {
            @Override
            public Set<String> protocols() {
                return Set.of("http");
            }

            @Override
            public boolean isRemote() {
                return true;
            }
        };
        ProtocolHandlers handlers = TestProtocols.of(new HttpProtocol(TestTexts.TRANSLATIONS), second);
        // at the start, when all singletons are made
        assertThatThrownBy(handlers::afterSingletonsInstantiated).isInstanceOf(IllegalStateException.class);
    }
}
