package net.haraldkreuzer.jslimserver.plugins.spotify;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies {@link SoloistEvent} parsing against the real Soloist 2.0.0.28 trace captured on Raspberry Pi 5. */
class SoloistEventTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    void parsesAllRealEventsFromRaspberryPiTraceFixture() throws Exception {
        List<String> lines;
        try (InputStream in = getClass().getResourceAsStream("/spotify/soloist-events.jsonl")) {
            assertThat(in).isNotNull();
            lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.isBlank())
                    .toList();
        }
        assertThat(lines).hasSizeGreaterThanOrEqualTo(15);

        List<SoloistEvent> events = lines.stream()
                .map(SoloistEvent::parse)
                .map(opt -> opt.orElseThrow(() -> new AssertionError("Expected parsed event")))
                .toList();

        assertThat(events.get(0)).isEqualTo(new SoloistEvent.AuthState(false, false, "JSlim Test"));
        assertThat(events.get(1)).isEqualTo(new SoloistEvent.AuthState(true, false, "JSlim Test"));
        assertThat(events.get(2)).isEqualTo(new SoloistEvent.DeviceChanged(true, "JSlim Test"));

        SoloistEvent.TrackChanged multiArtist = (SoloistEvent.TrackChanged) events.get(3);
        assertThat(multiArtist.track().uri()).isEqualTo("spotify:track:5ZRMMyzqrLulVxtyviNwm5");
        assertThat(multiArtist.track().title()).isEqualTo("Sign Me Out");
        assertThat(multiArtist.track().artist()).isEqualTo("Lulu Rouge, Fanney Osk");
        assertThat(multiArtist.track().album()).isEqualTo("The Song Is In The Drum");
        assertThat(multiArtist.track().coverUrl())
                .isEqualTo("https://i.scdn.co/image/ab67616d0000b27363bfd464435836553f497039");
        assertThat(multiArtist.track().durationMs()).isEqualTo(278_666L);

        assertThat(events.get(4)).isEqualTo(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED));
        assertThat(events.get(5)).isEqualTo(new SoloistEvent.ContextChanged(new SoloistEvent.ContextInfo(
                "spotify:playlist:37i9dQZEVXcUELAUJj45OP", "playlist", "Discover Weekly", null)));
        assertThat(events.get(6)).isEqualTo(new SoloistEvent.OptionsChanged(
                new SoloistEvent.Options(false, SoloistEvent.RepeatMode.OFF)));

        SoloistEvent.PlaybackState snapshot = (SoloistEvent.PlaybackState) events.get(7);
        assertThat(snapshot.status()).isEqualTo(SoloistEvent.Status.PAUSED);
        assertThat(snapshot.active()).isTrue();
        assertThat(snapshot.volume()).isEqualTo(40);
        assertThat(snapshot.canSeek()).isTrue();
        assertThat(snapshot.options()).isEqualTo(new SoloistEvent.Options(false, SoloistEvent.RepeatMode.OFF));
        assertThat(snapshot.position()).isEqualTo(new SoloistEvent.Position(0L, 1797286009457L, 0.0));
        assertThat(snapshot.track().title()).isEqualTo("Sign Me Out");
        assertThat(snapshot.context()).isEqualTo(new SoloistEvent.ContextInfo(
                "spotify:playlist:37i9dQZEVXcUELAUJj45OP", "playlist", "Discover Weekly", null));

        assertThat(events).contains(
                new SoloistEvent.PlaybackChanged(SoloistEvent.Status.BUFFERING),
                new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING),
                new SoloistEvent.VolumeChanged(100),
                new SoloistEvent.VolumeChanged(38),
                new SoloistEvent.PositionSync(new SoloistEvent.Position(69_030L, 1797286034026L, 1.0)),
                new SoloistEvent.PositionSync(new SoloistEvent.Position(130_392L, 1797286038525L, 0.0)));
    }

    @Test
    void parsesCommandResultErrorAndNonSeekablePlaybackState() {
        assertThat(SoloistEvent.parse("{\"type\":\"command_result\",\"command\":\"pause\"}"))
                .contains(new SoloistEvent.CommandResult("pause"));
        assertThat(SoloistEvent.parse("{\"type\":\"error\",\"message\":\"command requires authentication\"}"))
                .contains(new SoloistEvent.Error("command requires authentication"));

        SoloistEvent.PlaybackState noSeek = (SoloistEvent.PlaybackState) SoloistEvent.parse(
                "{\"type\":\"playback_state\",\"status\":\"playing\",\"is_active\":true,\"available_actions\":{\"pause\":{}}}")
                .orElseThrow();
        assertThat(noSeek.canSeek()).isFalse();

        assertThat(SoloistEvent.parse("not-json")).isEmpty();
        assertThat(SoloistEvent.parse("{}")).isEmpty();
        assertThat(SoloistEvent.parse("")).isEmpty();
    }

    @Test
    void serializesSoloistCommandsWithExpectedFieldsAndClamping() {
        JsonNode play = MAPPER.readTree(SoloistCommand.play());
        assertThat(play.get("type").asString()).isEqualTo("command");
        assertThat(play.get("command").asString()).isEqualTo("play");
        assertThat(play.has("uri")).isFalse();

        JsonNode playUri = MAPPER.readTree(SoloistCommand.play("spotify:playlist:37i9dQZEVXcUELAUJj45OP"));
        assertThat(playUri.get("command").asString()).isEqualTo("play");
        assertThat(playUri.get("uri").asString()).isEqualTo("spotify:playlist:37i9dQZEVXcUELAUJj45OP");

        assertThat(MAPPER.readTree(SoloistCommand.pause()).get("command").asString()).isEqualTo("pause");
        assertThat(MAPPER.readTree(SoloistCommand.skipNext()).get("command").asString()).isEqualTo("skip_next");
        assertThat(MAPPER.readTree(SoloistCommand.skipPrev()).get("command").asString()).isEqualTo("skip_prev");

        JsonNode seek = MAPPER.readTree(SoloistCommand.seek(45_000));
        assertThat(seek.get("command").asString()).isEqualTo("seek");
        assertThat(seek.get("position_ms").asLong()).isEqualTo(45_000L);
        assertThat(MAPPER.readTree(SoloistCommand.seek(-500)).get("position_ms").asLong()).isZero();

        JsonNode shuffle = MAPPER.readTree(SoloistCommand.setShuffle(true));
        assertThat(shuffle.get("command").asString()).isEqualTo("set_shuffle");
        assertThat(shuffle.get("enabled").asBoolean()).isTrue();

        JsonNode repeatCtx = MAPPER.readTree(SoloistCommand.setRepeatContext(true));
        assertThat(repeatCtx.get("command").asString()).isEqualTo("set_repeat_context");
        assertThat(repeatCtx.get("enabled").asBoolean()).isTrue();

        JsonNode repeatTrk = MAPPER.readTree(SoloistCommand.setRepeatTrack(false));
        assertThat(repeatTrk.get("command").asString()).isEqualTo("set_repeat_track");
        assertThat(repeatTrk.get("enabled").asBoolean()).isFalse();
    }
}
