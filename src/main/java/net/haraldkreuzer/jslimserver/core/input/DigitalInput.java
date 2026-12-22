package net.haraldkreuzer.jslimserver.core.input;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.player.VolumeFades;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.slimproto.AudioInputs;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The digital inputs of the Transporter (Perl: Slim::Plugin::DigitalInput::Plugin, Slim::Player::Transporter
 * setDigitalInput): play one, switch to it (power on with one plays it: core.player PlayerControl). Runs in the
 * player's mailbox.
 */
@Component
public class DigitalInput {

    private static final Logger LOGGER = LoggerFactory.getLogger(DigitalInput.class);

    /** Perl: @digital_inputs — the id of setdigitalinput, the name, the value of audp; the URL is source:id */
    public enum Input {
        AES_EBU("aes-ebu", "DIGITAL_INPUT_BALANCED_AES", 1),
        BNC_SPDIF("bnc-spdif", "DIGITAL_INPUT_BNC_SPDIF", 2),
        RCA_SPDIF("rca-spdif", "DIGITAL_INPUT_RCA_SPDIF", 3),
        TOSLINK("toslink", "DIGITAL_INPUT_OPTICAL_SPDIF", 4);

        private final String id;
        private final String token;
        private final int value;

        Input(String id, String token, int value) {
            this.id = id;
            this.token = token;
            this.value = value;
        }

        /** Perl: $input->{'value'} — what audp switches to */
        public int value() {
            return value;
        }

        /** The input of a source: URL */
        public static Optional<Input> ofUrl(String url) {
            return Arrays.stream(values()).filter(i -> i.url().equals(url)).findFirst();
        }

        public String id() {
            return id;
        }

        /** The name's string token */
        public String token() {
            return token;
        }

        /** Perl: $input->{'url'} — "$source_name:$id" */
        public String url() {
            return "source:" + id;
        }

        /** Perl: getFunctions — the input of setdigitalinput's _which */
        public static Optional<Input> of(String id) {
            return Arrays.stream(values()).filter(i -> i.id.equals(id)).findFirst();
        }
    }

    private final Players players;
    private final VolumeFades volumeFades;
    private final PlayerControl control;
    private final Translations translations;

    public DigitalInput(Players players, VolumeFades volumeFades, PlayerControl control,
                        Translations translations) {
        this.players = players;
        this.volumeFades = volumeFades;
        this.control = control;
        this.translations = translations;
    }

    /** Perl: Plugin::enabled($client), Transporter::hasDigitalIn */
    public static boolean has(Player player) {
        return player.profile().has(DeviceProfile.Feature.DIGITAL_IN);
    }

    /**
     * Perl: Transporter::setDigitalInput($url) — the playback reached a source: URL (overridePlayback): the volume,
     * then the input of the URL
     */
    void switchTo(PlayerId playerId, int input) {
        players.connected(playerId).filter(DigitalInput::has).ifPresent(player -> {
            LOGGER.info("{}: switching to digital input {}", playerId, input);
            // make sure volume is set, without changing temp setting — the stored one, not what a pause fade left
            volumeFades.restoreStoredVolume(player);
            AudioInputs.setDigitalInput(player, input);
        });
    }

    /**
     * Perl: DigitalInput::Plugin::updateDigitalInput — "Now playing from / &lt;input&gt;" on the display, the queue
     * cleared and the input played alone
     */
    public void play(Player player, Input input) {
        String name = translations.text(input.token());
        LOGGER.info("{}: calling addtracks on [{}] ({})", player.id(), name, input.url());
        Display.of(player).ifPresent(display -> {
            DisplayParts parts = new DisplayParts();
            parts.line = display.linesPerScreen() == 1
                    ? Arrays.asList(null, translations.text("NOW_PLAYING_FROM_DBL"))
                    : Arrays.asList(translations.text("NOW_PLAYING_FROM"), name);
            parts.overlay = Arrays.asList(null, display.symbols("notesymbol"));
            display.showBriefly(parts, 0);
        });
        PlayerId id = player.id();
        control.execute(id, new PlayerCommand.Clear());
        // Perl: playlist playtracks listRef [ $obj ]
        control.execute(id, new PlayerCommand.Load(List.of(new RemoteEntry(input.url(), name, null, 0)), 0, null,
                false, PlayerCommand.Origin.LIBRARY));
    }
}
