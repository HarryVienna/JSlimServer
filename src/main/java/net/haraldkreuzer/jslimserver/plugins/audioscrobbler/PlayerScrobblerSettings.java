package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.With;
import net.haraldkreuzer.jslimserver.core.settings.ChoicesFrom;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Hidden;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.util.List;
import java.util.Optional;

/**
 * Per-player AudioScrobbler settings (Perl: _client:<mac> in audioscrobbler.prefs),
 * stored in {@code prefs/players/<player>/plugins/audioscrobbler.yaml}.
 */
@With
public record PlayerScrobblerSettings(
        @Label("SETUP_PLUGIN_AUDIOSCROBBLER_PLAYER") @Help("SETUP_PLUGIN_AUDIOSCROBBLER_PLAYER_DESC")
        @ChoicesFrom("accounts.username")
        Optional<String> account,
        @Hidden
        List<@Valid QueuedTrack> queue
) {
    public PlayerScrobblerSettings {
        queue = List.copyOf(queue);
    }

    public static final PlayerScrobblerSettings DEFAULTS =
            new PlayerScrobblerSettings(Optional.empty(), List.of());

    public static final SettingsArea.PerPlayer<PlayerScrobblerSettings> AREA =
            new SettingsArea.PerPlayer<>("plugins/audioscrobbler", PlayerScrobblerSettings.class, device -> DEFAULTS);

    /**
     * A track to be submitted (or queued if Last.fm is unreachable).
     *
     * @param album  none for a track without one (a stream)
     * @param source "P" for chosen by user (library), "R" for radio/stream
     * @param loved  the user loves it: submitted with the rating L (Perl: loveTrack, $item->{r} = 'L')
     */
    public record QueuedTrack(
            @NotBlank String artist,
            @NotBlank String title,
            Optional<String> album,
            int trackNumber,
            int durationSeconds,
            long startedAtEpochSeconds,
            @NotBlank String source,
            boolean loved
    ) {
        public QueuedTrack withLoved(boolean loved) {
            return new QueuedTrack(artist, title, album, trackNumber, durationSeconds, startedAtEpochSeconds, source, loved);
        }

        /**
         * Last.fm rule: at least 30 seconds long if the duration is known (0: a title of a radio stream), must have
         * artist and title
         */
        public boolean isEligible() {
            return (durationSeconds == 0 || durationSeconds >= 30)
                    && artist != null && !artist.isBlank()
                    && title != null && !title.isBlank();
        }

        /**
         * Last.fm rule: 50% of duration or 240 seconds (4 minutes), whichever comes first; without a duration 30
         * seconds (Perl: $checktime = 30 for internet radio)
         */
        public long requiredPlayMillis() {
            return durationSeconds == 0 ? 30_000L : Math.min(durationSeconds * 500L, 240_000L);
        }

        /** the length as the protocol writes it: empty if not known (Perl: l => '' without a duration) */
        public String length() {
            return durationSeconds > 0 ? String.valueOf(durationSeconds) : "";
        }
    }
}