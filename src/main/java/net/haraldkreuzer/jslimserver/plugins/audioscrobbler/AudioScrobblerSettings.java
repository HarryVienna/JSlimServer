package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.With;
import net.haraldkreuzer.jslimserver.core.settings.ChangedBy;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.Secret;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Global AudioScrobbler settings (Perl: prefs/plugin/audioscrobbler.prefs), stored in
 * {@code prefs/plugins/audioscrobbler.yaml}.
 */
@With
public record AudioScrobblerSettings(
        @Label("SETUP_PLUGIN_AUDIOSCROBBLER_ENABLE_SCROBBLING") @Help("SETUP_PLUGIN_AUDIOSCROBBLER_ENABLE_SCROBBLING_DESC")
        boolean enableScrobbling,
        @Label("SETUP_PLUGIN_AUDIOSCROBBLER_INCLUDE_RADIO") @Help("SETUP_PLUGIN_AUDIOSCROBBLER_INCLUDE_RADIO_DESC")
        boolean includeRadio,
        @Label("PLUGIN_AUDIOSCROBBLER_IGNORE_GENRES") @Help("PLUGIN_AUDIOSCROBBLER_IGNORE_GENRES_DESC")
        List<String> ignoreGenres,
        @Label("PLUGIN_AUDIOSCROBBLER_IGNORE_ARTISTS") @Help("PLUGIN_AUDIOSCROBBLER_IGNORE_ARTISTS_DESC")
        List<String> ignoreArtists,
        @Label("PLUGIN_AUDIOSCROBBLER_IGNORE_ALBUMS") @Help("PLUGIN_AUDIOSCROBBLER_IGNORE_ALBUMS_DESC")
        List<String> ignoreAlbums,
        @Label("PLUGIN_AUDIOSCROBBLER_IGNORE_TITLES") @Help("PLUGIN_AUDIOSCROBBLER_IGNORE_TITLES_DESC")
        List<String> ignoreTitles,
        // Perl: Settings.pm — accounts are added with name and password (checked by a handshake) and deleted
        @Label("SETUP_PLUGIN_AUDIOSCROBBLER_ACCOUNTS") @Help("SETUP_PLUGIN_AUDIOSCROBBLER_ACCOUNTS_DESC")
        @ChangedBy(add = AudioScrobblerAccounts.ADD, remove = AudioScrobblerAccounts.REMOVE)
        List<@Valid Account> accounts
) {
    public AudioScrobblerSettings {
        ignoreGenres = List.copyOf(ignoreGenres);
        ignoreArtists = List.copyOf(ignoreArtists);
        ignoreAlbums = List.copyOf(ignoreAlbums);
        ignoreTitles = List.copyOf(ignoreTitles);
        accounts = List.copyOf(accounts);
    }

    public static final AudioScrobblerSettings DEFAULTS = new AudioScrobblerSettings(
            true, false, List.of(), List.of(), List.of(), List.of(), List.of()
    );

    public static final SettingsArea.Global<AudioScrobblerSettings> AREA =
            new SettingsArea.Global<>("plugins/audioscrobbler", AudioScrobblerSettings.class, DEFAULTS);

    public Optional<Account> findAccount(String username) {
        if (username == null || username.isBlank() || "0".equals(username)) return Optional.empty();
        return accounts.stream().filter(a -> a.username().equals(username)).findFirst();
    }

    /**
     * Perl: checkScrobble — a track is not scrobbled when its title, artist, album or one of its genres contains one
     * of the words of the lists, ignoring case ({@code =~ /\Q$_\E/i}). Unlike Perl: Perl looks at the first genre
     * ($track->genre), here every genre of the track counts.
     */
    public boolean isIgnored(String artist, String album, String title, List<String> genres) {
        return matches(ignoreArtists, artist)
                || matches(ignoreAlbums, album)
                || matches(ignoreTitles, title)
                || genres.stream().anyMatch(genre -> matches(ignoreGenres, genre));
    }

    private static boolean matches(List<String> words, String value) {
        if (value == null || value.isEmpty() || words.isEmpty()) return false;
        String lower = value.toLowerCase(Locale.ROOT);
        return words.stream().map(word -> word.trim().toLowerCase(Locale.ROOT))
                .anyMatch(word -> !word.isEmpty() && lower.contains(word));
    }

    /**
     * @param username    Last.fm username
     * @param passwordMd5 32-char hex MD5 of the cleartext password
     * @param apiUrl      optional custom handshake URL
     */
    @With
    public record Account(
            @Label("SETUP_USERNAME") @NotBlank String username,
            @Label("SETUP_PASSWORD") @Secret @Pattern(regexp = "[0-9a-fA-F]{32}") String passwordMd5,
            @Label("PLUGIN_AUDIOSCROBBLER_API_URL") @Help("PLUGIN_AUDIOSCROBBLER_API_URL_DESC") Optional<String> apiUrl
    ) {
        public Account {
            passwordMd5 = passwordMd5.toLowerCase(Locale.ROOT);
        }

        public static String hashCleartextPassword(String cleartext) {
            return md5Hex(cleartext);
        }

        /** The MD5 of a text (UTF-8) as 32 lower-case hex digits: the password hash, the handshake's token */
        static String md5Hex(String text) {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("MD5")
                        .digest(text.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("MD5 is part of every JVM", e);
            }
        }
    }
}