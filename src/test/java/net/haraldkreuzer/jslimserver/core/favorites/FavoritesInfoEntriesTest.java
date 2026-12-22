package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.menu.info.BitrateEntry;
import java.util.OptionalInt;
import net.haraldkreuzer.jslimserver.core.menu.info.PlayQueueEntries;
import net.haraldkreuzer.jslimserver.core.menu.info.StreamInfoMenu;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSoundSource;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.menu.info.AlbumInfoMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.ArtistInfoMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.PlaylistInfoMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.TrackInfoMenu;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The favorites in the info menus and as alarm sounds (Perl: _objectInfoHandler, Slim::Utils::Alarm getPlaylists) */
class FavoritesInfoEntriesTest {

    @TempDir
    Path prefs;

    private SettingsStore store;
    private Favorites favorites;
    private final StreamInfoMenu streamInfo = new StreamInfoMenu(mock(PlayQueueEntries.class),
            mock(BitrateEntry.class));
    private final ArtistInfoMenu artistInfo = new ArtistInfoMenu();
    private final ProtocolHandlers protocols = mock(ProtocolHandlers.class);

    @BeforeEach
    void setUp() {
        store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), e -> { });
        favorites = new Favorites(store, new RemoteTracks(), protocols);
        new FavoritesInfoEntries(favorites, TestTexts.TRANSLATIONS, mock(TrackInfoMenu.class),
                streamInfo, mock(AlbumInfoMenu.class), artistInfo, mock(PlaylistInfoMenu.class)).register();
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private static Contributor placebo() {
        Contributor artist = new Contributor();
        artist.setId(7L);
        artist.setName("Placebo");
        return artist;
    }

    private DisplayEntry.FavoriteEntry entry(MenuContext context) {
        return (DisplayEntry.FavoriteEntry) artistInfo.menu(context, placebo()).items().stream()
                .filter(DisplayEntry.FavoriteEntry.class::isInstance).findFirst().orElseThrow();
    }

    @Test
    void saveThenRemove_withTheTextsOfTheClient() {
        Player player = mock(Player.class);
        DisplayEntry.FavoriteEntry save = entry(new MenuContext(player, true));
        assertThat(save.url()).isEqualTo("db:contributor.name=Placebo");
        assertThat(save.name()).isEqualTo("Placebo");
        assertThat(save.saved()).isFalse();
        assertThat(save.title()).isEqualTo(MenuText.token("JIVE_SAVE_TO_FAVORITES"));
        // Perl: after playitem — the three play entries come first
        assertThat(artistInfo.menu(new MenuContext(player, true), placebo()).items().getLast()).isEqualTo(save);

        favorites.add(new Playable(save.url(), save.name(), UrlKind.AUDIO, Optional.empty(), Optional.empty()));
        assertThat(entry(new MenuContext(player, true)).title()).isEqualTo(MenuText.token("JIVE_DELETE_FROM_FAVORITES"));
        assertThat(entry(new MenuContext(player, false)).title()).isEqualTo(MenuText.token("FAVORITES_REMOVE"));
        assertThat(entry(new MenuContext(player, false)).saved()).isTrue();
    }

    @Test
    void aStreamIsSavedWithItsUrlAndTheTitleOfItsEntry() {
        var about = new StreamInfoMenu.About(new RemoteTracks().updateOrCreate("http://fm4/stream"), "FM4", null,
                OptionalInt.empty());
        assertThat(streamInfo.menu(new MenuContext(null, false), about).items().getFirst()).isEqualTo(
                new DisplayEntry.FavoriteEntry(MenuText.text("Save to Favorites"), "http://fm4/stream", "FM4", false));
    }

    @Test
    void aStreamRecognizesSavedBookmarkViaFavoritesFind() {
        when(protocols.bookmark("spotifyconnect://p1")).thenReturn(Optional.of(new ProtocolHandler.Bookmark(
                "spotify:playlist:abc", "Discover Weekly", "https://i.scdn.co/image/cover")));

        var about = new StreamInfoMenu.About(new RemoteTracks().updateOrCreate("spotifyconnect://p1"), "Spotify Connect",
                null, OptionalInt.empty());
        assertThat(streamInfo.menu(new MenuContext(null, false), about).items().getFirst()).isEqualTo(
                new DisplayEntry.FavoriteEntry(MenuText.text("Save to Favorites"), "spotifyconnect://p1",
                        "Spotify Connect", false));

        favorites.add(Playable.audio("spotifyconnect://p1", "Spotify Connect"));
        assertThat(favorites.at(FavoritePath.of(0)).orElseThrow().url()).contains("spotify:playlist:abc");
        assertThat(streamInfo.menu(new MenuContext(null, false), about).items().getFirst()).isEqualTo(
                new DisplayEntry.FavoriteEntry(MenuText.text("Remove from Favorites"), "spotifyconnect://p1",
                        "Spotify Connect", true));
    }

    @Test
    void withoutAPlayerInTheServersLanguage() {
        // Perl: cstring(undef, …) is the server's string, whatever the request's language
        assertThat(entry(new MenuContext(null, false)).title()).isEqualTo(MenuText.text("Save to Favorites"));
    }

    @Test
    void theFavoritesAreAlarmSoundsBeforeTheSavedPlaylists() {
        favorites.add(new Playable("http://fm4/stream", "FM4", UrlKind.AUDIO, Optional.empty(), Optional.empty()));
        favorites.add(new Playable("http://feed.opml", "Feed", UrlKind.LINK, Optional.empty(), Optional.empty()));
        AlarmSoundSource later = new AlarmSoundSource() {
            @Override
            public int position() {
                return 10;
            }

            @Override
            public List<AlarmSounds.Kind> kinds() {
                return List.of(new AlarmSounds.Kind("Sounds", List.of(), false));
            }
        };
        @SuppressWarnings("unchecked")
        ObjectProvider<AlarmSoundSource> sources = mock(ObjectProvider.class);
        when(sources.stream()).thenAnswer(i -> Stream.of(later, new FavoritesAlarmSounds(favorites, TestTexts.TRANSLATIONS)));
        PlaylistService playlists = mock(PlaylistService.class);
        when(playlists.savedPlaylists()).thenReturn(List.of());

        List<AlarmSounds.Kind> kinds = new AlarmSounds(playlists, TestTexts.TRANSLATIONS, sources).all();
        assertThat(kinds).extracting(AlarmSounds.Kind::name)
                .containsExactly("The current playlist", "Favorites", "Playlists", "Sounds");
        // Perl: all — audio and playlists only
        assertThat(kinds.get(1).sounds()).extracting(AlarmSounds.Sound::title).containsExactly("FM4");
    }
}
