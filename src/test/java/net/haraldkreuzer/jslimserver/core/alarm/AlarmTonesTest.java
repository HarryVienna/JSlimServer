package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.randommix.RandomMixAlarmSounds;
import net.haraldkreuzer.jslimserver.core.tones.Tone;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The server's own sounds in the choice of alarm sounds */
class AlarmTonesTest {

    private final AlarmTones tones = new AlarmTones(TestTexts.TRANSLATIONS);

    @Test
    void oneKindWithTheSoundsOfTheCatalogInItsOrder() {
        List<AlarmSounds.Kind> kinds = tones.kinds();

        assertThat(kinds).hasSize(1);
        AlarmSounds.Kind kind = kinds.getFirst();
        assertThat(kind.name()).isEqualTo("Sounds");
        assertThat(kind.singleItem()).isFalse();
        assertThat(kind.sounds()).extracting(AlarmSounds.Sound::title)
                .containsExactly("Beep", "Singing Bowl", "Chime", "Gentle", "Marimba");
        assertThat(kind.sounds()).extracting(sound -> sound.url().orElseThrow())
                .containsExactly("tone://beep", "tone://singing-bowl", "tone://chime", "tone://gentle",
                        "tone://marimba");
        assertThat(kind.sounds()).allSatisfy(sound -> assertThat(sound.image()).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSoundsComeLast_afterRandomMix_andAreFoundByTheirUrl() {
        PlaylistService playlists = mock(PlaylistService.class);
        when(playlists.savedPlaylists()).thenReturn(List.of());
        ObjectProvider<AlarmSoundSource> sources = mock(ObjectProvider.class);
        when(sources.stream()).thenAnswer(call -> Stream.of(tones, new RandomMixAlarmSounds(TestTexts.TRANSLATIONS)));
        AlarmSounds sounds = new AlarmSounds(playlists, TestTexts.TRANSLATIONS, sources);

        assertThat(sounds.all()).extracting(AlarmSounds.Kind::name)
                .containsExactly("The current playlist", "Playlists", "Random Mix", "Sounds");
        assertThat(sounds.find(Tone.CHIME.url())).map(AlarmSounds.Sound::title).isEqualTo(Optional.of("Chime"));
    }
}
