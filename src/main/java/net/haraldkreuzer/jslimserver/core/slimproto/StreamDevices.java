package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.VolumeFades;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Gives each player its {@link StreamDevice} at its first HELO */
@Component
public class StreamDevices {

    private final PlayerSettingsService settings;
    private final SettingsStore store;
    private final DeviceSettings deviceSettings;
    private final ServerHost serverHost;
    private final PlayerMailboxes mailboxes;
    private final ApplicationEventPublisher events;
    private final VolumeFades fades;

    public StreamDevices(PlayerSettingsService settings, SettingsStore store, DeviceSettings deviceSettings,
                         ServerHost serverHost, PlayerMailboxes mailboxes,
                         ApplicationEventPublisher events, VolumeFades fades) {
        this.fades = fades;
        this.settings = settings;
        this.store = store;
        this.deviceSettings = deviceSettings;
        this.serverHost = serverHost;
        this.mailboxes = mailboxes;
        this.events = events;
    }

    /** The player's stream device, made once and kept over reconnects; in the player's mailbox */
    public StreamDevice attach(Player player) {
        Optional<StreamDevice> known = StreamDevice.of(player);
        if (known.isPresent()) {
            known.get().reconnected();
        } else {
            StreamDevice.attach(player, new StreamDevice(player, () -> settings.get(PlayerSettings.AREA, player.id()),
                    () -> (int) store.get(ServerSettings.AREA).streaming().buffer().toSeconds(), deviceSettings,
                    fades, serverHost.httpPort(), mailboxes.of(player.id()), events::publishEvent,
                    () -> System.currentTimeMillis() / 1000.0));
        }
        return StreamDevice.of(player).orElseThrow();
    }
}
