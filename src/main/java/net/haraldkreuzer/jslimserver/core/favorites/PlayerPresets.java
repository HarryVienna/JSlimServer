package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Stores a player's button presets (slots 1–10) in {@link PlayerSettings}, resolving session-bound URLs through
 * {@link ProtocolHandlers#bookmark} at the storage boundary.
 */
@Service
public class PlayerPresets {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerPresets.class);

    private final PlayerSettingsService settings;
    private final ProtocolHandlers protocols;

    public PlayerPresets(PlayerSettingsService settings, ProtocolHandlers protocols) {
        this.settings = settings;
        this.protocols = Objects.requireNonNull(protocols, "protocols");
    }

    /**
     * Saves {@code playable} (resolved via {@link ProtocolHandlers#bookmark} if applicable) into preset slot 1–10;
     * ignores invalid slots or incomplete entries.
     *
     * @return the entry actually stored (with resolved bookmark URL, title and image)
     */
    public Playable store(PlayerId playerId, int slot, Playable playable) {
        Playable resolved = playable.url() == null ? playable : protocols.bookmark(playable.url())
                .map(b -> new Playable(b.url(), b.title(), playable.kind(), playable.parser(),
                        playable.image().or(() -> Optional.ofNullable(b.image()))))
                .orElse(playable);
        PlayerSettings.Preset.of(slot, resolved).ifPresent(preset -> {
            settings.update(PlayerSettings.AREA, playerId, s -> s.withPreset(preset));
            LOGGER.info("{}: saved preset {} '{}' -> {}", playerId, slot, preset.title(), preset.url());
        });
        return resolved;
    }

    /**
     * Replaces all preset slots of {@code playerId} (keeping existing images on unchanged URLs), resolving
     * session-bound URLs through {@link ProtocolHandlers#bookmark} at the storage boundary.
     */
    public SettingsValues.Outcome<PlayerSettings> replaceAll(PlayerId playerId, List<PlayerSettings.Preset> presets) {
        List<PlayerSettings.Preset> resolved = presets.stream().map(this::resolve).toList();
        SettingsValues.Outcome<PlayerSettings> outcome = settings.tryUpdate(PlayerSettings.AREA, playerId,
                s -> new SettingsValues.Outcome.Valid<>(s.withPresetsKeepingImages(resolved)));
        if (outcome.errors().isEmpty()) {
            LOGGER.info("{}: saved {} preset(s)", playerId, resolved.size());
        }
        return outcome;
    }

    private PlayerSettings.Preset resolve(PlayerSettings.Preset preset) {
        return protocols.bookmark(preset.url())
                .map(b -> new PlayerSettings.Preset(
                        preset.slot(),
                        b.url(),
                        b.title(),
                        preset.kind(),
                        preset.parser(),
                        preset.image().or(() -> Optional.ofNullable(b.image()))))
                .orElse(preset);
    }
}
