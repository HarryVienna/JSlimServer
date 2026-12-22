package net.haraldkreuzer.jslimserver.plugins.spotify;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.With;
import net.haraldkreuzer.jslimserver.core.settings.ChangedBy;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.Secret;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.util.Optional;

/**
 * Global settings for the Spotify Connect plugin (Soloist + PipeWire), stored in {@code prefs/plugins/spotify.yaml}.
 */
@With
public record SpotifySettings(
        @Label("PLUGIN_SPOTIFY_API_KEY") @Help("PLUGIN_SPOTIFY_API_KEY_DESC")
        @Secret @ChangedBy(add = SpotifyPlugin.SET_API_KEY, remove = SpotifyPlugin.CLEAR_API_KEY)
        String apiKey,
        @Label("PLUGIN_SPOTIFY_SOLOIST_BINARY") @Help("PLUGIN_SPOTIFY_SOLOIST_BINARY_DESC") @NotBlank
        String soloistBinary,
        @Label("PLUGIN_SPOTIFY_DATA_DIR") @Help("PLUGIN_SPOTIFY_DATA_DIR_DESC")
        Optional<String> dataDir,
        @Label("PLUGIN_SPOTIFY_AUDIO_FORMAT") @Help("PLUGIN_SPOTIFY_AUDIO_FORMAT_DESC")
        AudioFormat audioFormat,
        @Label("PLUGIN_SPOTIFY_CACHE_SIZE_MB") @Help("PLUGIN_SPOTIFY_CACHE_SIZE_MB_DESC") @Min(100) @Max(10000)
        int cacheSizeMb,
        @Label("PLUGIN_SPOTIFY_PW_RECORD_BINARY") @Help("PLUGIN_SPOTIFY_PW_RECORD_BINARY_DESC") @NotBlank
        String pwRecordBinary,
        @Label("PLUGIN_SPOTIFY_PACTL_BINARY") @Help("PLUGIN_SPOTIFY_PACTL_BINARY_DESC") @NotBlank
        String pactlBinary
) {

    /** Raw PCM capture profile used by {@code pw-record} and matched by {@code FfmpegCommand}. */
    public enum AudioFormat {
        @Label("PLUGIN_SPOTIFY_FORMAT_S16_44100")
        S16_44100("s16", 44_100, 2, "audio/x-raw-s16le;rate=44100;channels=2", 1411),
        @Label("PLUGIN_SPOTIFY_FORMAT_S24_44100")
        S24_44100("s24", 44_100, 2, "audio/x-raw-s24le;rate=44100;channels=2", 2117),
        @Label("PLUGIN_SPOTIFY_FORMAT_S24_48000")
        S24_48000("s24", 48_000, 2, "audio/x-raw-s24le;rate=48000;channels=2", 2304);

        private final String pwFormat;
        private final int sampleRate;
        private final int channels;
        private final String contentType;
        private final int bitrateKbps;

        AudioFormat(String pwFormat, int sampleRate, int channels, String contentType, int bitrateKbps) {
            this.pwFormat = pwFormat;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.contentType = contentType;
            this.bitrateKbps = bitrateKbps;
        }

        public String pwFormat() {
            return pwFormat;
        }

        public int sampleRate() {
            return sampleRate;
        }

        public int channels() {
            return channels;
        }

        public String contentType() {
            return contentType;
        }

        public int bitrateKbps() {
            return bitrateKbps;
        }
    }

    public static final SpotifySettings DEFAULTS = new SpotifySettings(
            "",
            "/usr/local/bin/soloist",
            Optional.empty(),
            AudioFormat.S24_44100,
            256,
            "pw-record",
            "pactl"
    );

    public static final SettingsArea.Global<SpotifySettings> AREA =
            new SettingsArea.Global<>("plugins/spotify", SpotifySettings.class, DEFAULTS);

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }
}
