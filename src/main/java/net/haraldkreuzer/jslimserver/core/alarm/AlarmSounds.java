package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * What an alarm can play (Perl: Slim::Utils::Alarm getPlaylists): the current playlist, the saved playlists and the
 * kinds of the {@link AlarmSoundSource}s before and after them (the favorites; Random Mix and the server's own sounds).
 */
@Component
public class AlarmSounds {

    /**
     * A sound: its title, url (empty: the current playlist) and picture (a station's logo: an external URL or a path of
     * the server's files)
     */
    public record Sound(String title, Optional<String> url, Optional<String> image) {
    }

    /** A kind of sounds: its translated name, the sounds, and whether it is a single sound shown on its own */
    public record Kind(String name, List<Sound> sounds, boolean singleItem) {
    }

    private final PlaylistService playlists;
    private final ObjectProvider<AlarmSoundSource> sources;
    private final Translations translations;

    public AlarmSounds(PlaylistService playlists, Translations translations, ObjectProvider<AlarmSoundSource> sources) {
        this.translations = translations;
        this.playlists = playlists;
        this.sources = sources;
    }

    /** Perl: getPlaylists */
    public List<Kind> all() {
        List<Kind> kinds = new ArrayList<>();
        kinds.add(new Kind(translations.lookup("CURRENT_PLAYLIST"),
                List.of(new Sound(translations.lookup("ALARM_USE_CURRENT_PLAYLIST"), Optional.empty(), Optional.empty())),
                true));

        List<AlarmSoundSource> ordered = sources.stream()
                .sorted(Comparator.comparingInt(AlarmSoundSource::position)).toList();
        for (AlarmSoundSource source : ordered) if (source.position() < 0) kinds.addAll(source.kinds());

        // Perl: Slim::Schema->rs('Playlist')->getPlaylists — 'all'
        List<Sound> saved = new ArrayList<>();
        for (Track playlist : playlists.savedPlaylists()) {
            saved.add(new Sound(playlist.getTitle(), Optional.of(playlist.getUrl()), Optional.empty()));
        }
        saved.sort(Comparator.comparing(sound -> String.valueOf(sound.title())));
        kinds.add(new Kind(translations.lookup("PLAYLISTS"), saved, false));
        for (AlarmSoundSource source : ordered) if (source.position() >= 0) kinds.addAll(source.kinds());
        return kinds;
    }

    /** The sound of the URL, empty if no kind offers it (a URL a client set itself) */
    public Optional<Sound> find(String url) {
        if (url == null) return Optional.empty();
        return all().stream().flatMap(kind -> kind.sounds().stream())
                .filter(sound -> sound.url().filter(url::equals).isPresent()).findFirst();
    }
}
