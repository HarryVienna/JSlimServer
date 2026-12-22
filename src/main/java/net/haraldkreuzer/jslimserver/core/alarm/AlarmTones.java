package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.tones.Tone;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * The server's own sounds ({@link Tone}) as sounds of an alarm: one kind after Random Mix, the offered sounds in the
 * order of the catalog. Unlike Perl: the LMS offered the natural sounds of mysqueezebox.com here
 * (Slim::Plugin::Sounds), which is gone. The picture is the protocol's icon, so a sound has none of its own.
 */
@Component
public class AlarmTones implements AlarmSoundSource {

    private final Translations translations;

    public AlarmTones(Translations translations) {
        this.translations = translations;
    }

    /** After the saved playlists and Random Mix */
    @Override
    public int position() {
        return 20;
    }

    @Override
    public List<AlarmSounds.Kind> kinds() {
        List<AlarmSounds.Sound> sounds = Tone.offered().stream()
                .map(tone -> new AlarmSounds.Sound(translations.text(tone.token()), Optional.of(tone.url()),
                        Optional.empty()))
                .toList();
        return List.of(new AlarmSounds.Kind(translations.text("TONES"), sounds, false));
    }
}
