package net.haraldkreuzer.jslimserver.core.tones;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import net.haraldkreuzer.jslimserver.core.streaming.SourceException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The server's own sounds: each has its file and its names, and tone:// plays it in a loop */
class ToneTest {

    private final ToneProtocol protocol = new ToneProtocol();

    @Test
    void everySoundHasAnMp3OfItsOwnThatALoopCanHold() throws IOException {
        for (Tone tone : Tone.values()) {
            try (InputStream in = Tone.class.getClassLoader().getResourceAsStream(tone.resource())) {
                assertThat(in).as(tone.resource()).isNotNull();
                byte[] data = in.readAllBytes();
                // an MP3 frame right at the start (no tag): the loop joins frame to frame
                assertThat(data[0] & 0xFF).as(tone.id()).isEqualTo(0xFF);
                assertThat(data[1] & 0xE0).as(tone.id()).isEqualTo(0xE0);
                assertThat(data.length).as(tone.id()).isLessThan(1024 * 1024);
            }
        }
    }

    @Test
    void everySoundHasItsNameInGermanAndEnglish() {
        for (String token : Tone.offered().stream().map(Tone::token).toList()) {
            assertThat(TestTexts.TRANSLATIONS.lookup(Language.of("DE"), token)).as(token).isNotBlank();
            assertThat(TestTexts.TRANSLATIONS.lookup(Language.EN, token)).as(token).isNotBlank();
        }
        assertThat(TestTexts.TRANSLATIONS.lookup(Language.of("DE"), "TONES")).isEqualTo("Klänge");
        assertThat(TestTexts.TRANSLATIONS.lookup(Language.EN, "TONES")).isEqualTo("Sounds");
        assertThat(TestTexts.TRANSLATIONS.lookup(Language.of("DE"), Tone.SINGING_BOWL.token())).isEqualTo("Klangschale");
    }

    @Test
    void theBackupAlarmIsASoundOfItsOwn_butNotOffered() {
        assertThat(Tone.offered()).containsExactly(Tone.BEEP, Tone.SINGING_BOWL, Tone.CHIME, Tone.GENTLE, Tone.MARIMBA);
        assertThat(Tone.BACKUP.url()).isEqualTo("tone://backup");
        assertThat(TestTexts.TRANSLATIONS.lookup(Language.EN, Tone.BACKUP.token())).isEqualTo("Backup Alarm");
    }

    @Test
    void theIdsAreDistinct_andTheUrlLeadsBackToTheSound() {
        assertThat(Arrays.stream(Tone.values()).map(Tone::id)).doesNotHaveDuplicates();
        for (Tone tone : Tone.values()) assertThat(Tone.of(tone.url())).contains(tone);
        assertThat(Tone.BEEP.url()).isEqualTo("tone://beep");
    }

    @Test
    void anotherUrlOrAnUnknownIdIsNoSound() {
        assertThat(Tone.of("tone://doorbell")).isEmpty();
        assertThat(Tone.of("tone://")).isEmpty();
        assertThat(Tone.of("loop://host/beep")).isEmpty();
        assertThat(Tone.of(null)).isEmpty();
    }

    @Test
    void toneRepeatsItsSoundWithoutEnd() throws Exception {
        assertThat(protocol.protocols()).containsExactly("tone");
        assertThat(protocol.isRemote()).isTrue();
        assertThat(protocol.shouldLoop()).isTrue();

        byte[] once;
        try (InputStream in = Tone.class.getClassLoader().getResourceAsStream(Tone.BEEP.resource())) {
            once = in.readAllBytes();
        }
        try (RemoteStream stream = protocol.openStream(Tone.BEEP.url(), title -> { }).orElseThrow().looped()) {
            assertThat(stream.format()).isEqualTo("mp3");
            assertThat(stream.bitrateKbps()).isZero();
            byte[] twice = stream.audio().readNBytes(once.length * 2);
            assertThat(Arrays.copyOfRange(twice, 0, once.length)).isEqualTo(once);
            assertThat(Arrays.copyOfRange(twice, once.length, twice.length)).isEqualTo(once);
        }
    }

    @Test
    void anUnknownSoundDoesNotOpen() {
        assertThatThrownBy(() -> protocol.openStream("tone://doorbell", title -> { }))
                .isInstanceOf(SourceException.class)
                .extracting(e -> ((SourceException) e).token()).isEqualTo("PROBLEM_OPENING");
    }

    @Test
    void itShowsTheIconOfTheSoundsAndNoTitleOfItsOwn() {
        assertThat(protocol.icon()).contains("html/images/sounds.png");
        assertThat(protocol.metadata(new RemoteMetadata.Source(Tone.BEEP.url(), null, null, null, null))).hasValueSatisfying(meta -> {
            assertThat(meta.title()).isNull();
            assertThat(meta.cover()).isEqualTo("html/images/sounds.png");
            assertThat(meta.type()).isEqualTo("MP3");
            assertThat(meta.bitrate()).isNull();
        });
    }
}
