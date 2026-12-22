package net.haraldkreuzer.jslimserver.core.randommix;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** randomplay:// (Perl: RandomPlay::ProtocolHandler::overridePlayback) and the mixes as alarm sounds. */
class RandomMixProtocolTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:cc:cc:03");

    private final RandomMix mix = mock(RandomMix.class);
    private final RandomMixProtocol protocol = new RandomMixProtocol(mix);

    @Test
    void reachingTheUrlStartsTheMixOfItsKindWithTheFade() {
        assertThat(protocol.overridePlayback(ID, "randomplay://album", 20.0)).isTrue();
        verify(mix).startFromUrl(ID,MixType.ALBUM, null, false, 20.0);
    }

    @Test
    void theQueryNamesTheGenresAndAOneOff() {
        protocol.overridePlayback(ID, "randomplay://track?genres=Rock%2CJazz&dontContinue=1", null);
        verify(mix).startFromUrl(ID,MixType.TRACK, Set.of("Rock", "Jazz"), true, null);
    }

    @Test
    void anUnknownKindStartsNothing() {
        assertThat(protocol.overridePlayback(ID, "randomplay://genre", null)).isTrue();
        verifyNoInteractions(mix);
    }

    @Test
    void theAlarmSoundsAreTheFourMixes() {
        // Perl: addPlaylists('PLUGIN_RANDOMPLAY', [track, contributor, album, year])
        AlarmSounds.Kind kind = new RandomMixAlarmSounds(TestTexts.TRANSLATIONS).kinds().getFirst();
        assertThat(kind.sounds()).extracting(sound -> sound.url().orElseThrow()).containsExactly("randomplay://track",
                "randomplay://contributor", "randomplay://album", "randomplay://year");
    }
}
