package net.haraldkreuzer.jslimserver.core.randommix;

import net.haraldkreuzer.jslimserver.core.alarm.AlarmSoundSource;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The mixes as sounds of an alarm (Perl: Slim::Utils::Alarm->addPlaylists('PLUGIN_RANDOMPLAY', …) in RandomPlay's
 * initPlugin): one kind with the four mixes, after the saved playlists.
 */
@Component
public class RandomMixAlarmSounds implements AlarmSoundSource {

    private final Translations translations;

    public RandomMixAlarmSounds(Translations translations) {
        this.translations = translations;
    }

    /** Perl: addPlaylists — after the saved playlists */
    @Override
    public int position() {
        return 10;
    }

    /** Perl: { title => '{PLUGIN_RANDOM_TRACK}', url => 'randomplay://track' } … */
    @Override
    public List<AlarmSounds.Kind> kinds() {
        List<AlarmSounds.Sound> sounds = Arrays.stream(MixType.values())
                .map(type -> new AlarmSounds.Sound(translations.text(type.token()),
                        Optional.of(RandomMixProtocol.url(type)), Optional.empty()))
                .toList();
        return List.of(new AlarmSounds.Kind(translations.text("RANDOMMIX"), sounds, false));
    }
}
