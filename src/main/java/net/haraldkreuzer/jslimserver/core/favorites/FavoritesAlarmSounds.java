package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.alarm.AlarmSoundSource;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The favorites as sounds of an alarm (Perl: Slim::Utils::Alarm getPlaylists — "Add favorites flattened out into a
 * single level, only including audio & playlist entries"), before the saved playlists.
 */
@Component
public class FavoritesAlarmSounds implements AlarmSoundSource {

    private final Favorites favorites;
    private final Translations translations;

    public FavoritesAlarmSounds(Favorites favorites, Translations translations) {
        this.favorites = favorites;
        this.translations = translations;
    }

    @Override
    public int position() {
        return -10;
    }

    /** Perl: type FAVORITES, items $favsObject->all */
    @Override
    public List<AlarmSounds.Kind> kinds() {
        List<AlarmSounds.Sound> sounds = favorites.all().stream()
                .map(f -> new AlarmSounds.Sound(f.title(), f.url(), f.image()))
                .toList();
        return List.of(new AlarmSounds.Kind(translations.text("FAVORITES"), sounds, false));
    }
}
