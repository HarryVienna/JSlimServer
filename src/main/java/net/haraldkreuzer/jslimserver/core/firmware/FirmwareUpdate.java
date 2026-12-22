package net.haraldkreuzer.jslimserver.core.firmware;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.DeviceConnection;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceFrames;
import net.haraldkreuzer.jslimserver.core.slimproto.StreamDevice;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayBlocker;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.slimproto.display.ScreenFonts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;

/**
 * The firmware update of a SlimProto player (Perl: Slimproto _hello_handler and _update_request_handler,
 * Squeezebox::needsUpgrade, Squeezebox2::upgradeFirmware, Squeezebox::upgradeFirmware_SDK5): at the HELO a player
 * that needs another firmware is stopped, asked to request it (ureq) and shows "needs upgrade"; when it asks
 * (UREQ) the image goes to it in parts of 1024 bytes (upda) with a progress bar, then updn — it flashes and comes back
 * with a new HELO. Runs in the player's mailbox; the sending on a virtual thread of its own.
 * <p>
 * TODO Perl: the visualizer off (modeParam 'visu' [0], not per screen in Java); showBriefly 'firstline'; the
 * notification firmware_upgrade (CLI listen, comes with the CLI).
 */
@Component
public class FirmwareUpdate {

    private static final Logger LOGGER = LoggerFactory.getLogger(FirmwareUpdate.class);

    /** Perl: $client->block(..., 'upgrade') */
    static final String BLOCK_NAME = "upgrade";
    /** Perl: read(FS, my $buf, 1024) */
    static final int PART = 1024;
    /** Perl: ($fraction - $lastFraction) > (1/40) — the progress bar is drawn again after a 40th */
    private static final double PROGRESS_STEP = 1.0 / 40;
    /** The sending waits while more than this is queued for the player, so the bar shows what it has */
    private static final long MAX_QUEUED = 16 * PART;
    /** Perl: the fonts of the upgrade messages */
    private static final Map<String, ScreenFonts> FONTS = Map.of(
            "graphic-320x32", new ScreenFonts.Family("light"),
            "graphic-160x32", new ScreenFonts.Family("light_n"),
            "graphic-280x16", new ScreenFonts.Family("small"));

    private final Firmware firmware;
    private final DisplayBlocker blockScreen;
    private final PlayerControl control;
    private final PlayerMailboxes mailboxes;
    private final Translations translations;

    public FirmwareUpdate(Firmware firmware, DisplayBlocker blockScreen, PlayerControl control,
                          PlayerMailboxes mailboxes, Translations translations) {
        this.firmware = firmware;
        this.blockScreen = blockScreen;
        this.control = control;
        this.mailboxes = mailboxes;
        this.translations = translations;
    }

    /**
     * Perl: the end of _hello_handler — a player that needs another firmware is stopped, asked for the update and
     * blocked with "needs upgrade"; else a block screen left from before goes (several firmware versions stacked
     * them). Perl: needsUpgrade — the image missing, "Firmware missing" (once here, Perl at each needsUpgrade).
     *
     * @return true if the player is to update
     */
    public boolean connected(Player player) {
        Firmware.Decision decision = firmware.decision(player);
        player.needsUpgrade(decision instanceof Firmware.Decision.Upgrade);
        if (decision instanceof Firmware.Decision.Missing) showMissing(player, null);
        if (!(decision instanceof Firmware.Decision.Upgrade)) {
            // workaround to handle multiple firmware versions causing blocking modes to stack
            while (blockScreen.blockName(player).isPresent()) blockScreen.unblock(player);
            return false;
        }
        // don't start playing if we're upgrading
        control.execute(player.id(), new PlayerCommand.Stop());
        // ask for an update if the player will do it automatically
        player.send(DeviceFrames.updateRequest());
        Display.of(player).ifPresent(display -> {
            display.showBrightness(player.profile().display().maxBrightness());
            blockScreen.block(player, Lines.builder()
                    .line0(translations.text("PLAYER_NEEDS_UPGRADE_1"))
                    .line1(player.profile().has(DeviceProfile.Feature.HOLD_BRIGHTNESS_TO_UPGRADE)
                            ? translations.text("PLAYER_NEEDS_UPGRADE_2") : "")
                    .fonts(FONTS)
                    .screen2(Lines.empty())
                    .build(), BLOCK_NAME, false);
        });
        return true;
    }

    /**
     * Perl: _update_request_handler, Squeezebox2::upgradeFirmware — the player asks: the image of the revision it
     * needs (or of its own, "upgrading to same rev"); without it "Firmware missing" and updn after the message
     */
    public void requested(Player player) {
        LOGGER.info("{}: client requests firmware update", player.id());
        blockScreen.unblock(player);
        int to;
        if (firmware.decision(player) instanceof Firmware.Decision.Upgrade upgrade) {
            to = upgrade.to();
        } else {
            // if no upgrade path is given, then "upgrade" the client to itself
            to = Firmware.revision(player.revision());
            LOGGER.warn("{}: upgrading to same rev: {}", player.id(), to);
        }
        Resource file = firmware.file(player.profile().model(), to).orElse(null);
        if (file == null) {
            LOGGER.warn("{}: file does not exist: {}_{}.bin", player.id(), player.profile().model(), to);
            // send upgrade done when the error message is done being displayed: updn makes the player disconnect
            showMissing(player, () -> player.send(DeviceFrames.updateDone()));
            if (Display.of(player).isEmpty()) player.send(DeviceFrames.updateDone());
            return;
        }
        // Perl: $client->stop() — the device stops (strm q), whatever the playback
        StreamDevice.of(player).ifPresent(StreamDevice::stop);
        player.upgrading(true);
        String line = updatingLine(player, to);
        Display.of(player).ifPresent(display -> {
            // force brightness to dim if off
            if (display.brightness() == 0) display.showBrightness(1);
            // place in block mode so that brightness key is now ignored
            blockScreen.block(player, Lines.builder().line0(line).fonts(FONTS).build(), BLOCK_NAME, true);
        });
        LOGGER.info("{}: updating firmware with file {}", player.id(), file.getFilename());
        Thread.ofVirtual().name("firmware-" + player.id().value()).start(() -> send(player, file, line));
    }

    /**
     * Perl: UPDATING_FIRMWARE_&lt;MODEL&gt;, and for an update in two steps "(1 of 2)", "(2 of 2)" (Perl: the Boom
     * on its way through 30; here every model whose version file has such a way — Firmware.step)
     */
    private String updatingLine(Player player, int to) {
        String model = player.profile().model();
        String line = translations.text("UPDATING_FIRMWARE_" + model.toUpperCase(Locale.ROOT));
        OptionalInt step = firmware.step(model, Firmware.revision(player.revision()), to);
        if (step.isPresent()) line += " (" + step.getAsInt() + " " + translations.text("OUT_OF") + " 2)";
        return line;
    }

    /** How the sending of the image ended */
    enum Result { SENT, FAILED, DISCONNECTED }

    /**
     * Perl: upgradeFirmware_SDK5 — the parts, then unblock and updn. A read error ends the sending like the end of the
     * image (the player flashes what it has and comes back); a player that is gone gets nothing, it is unblocked at its
     * next HELO.
     */
    private void send(Player player, Resource file, String line) {
        if (transfer(player, file, line) == Result.DISCONNECTED) return;
        mailboxes.of(player.id()).post(() -> {
            blockScreen.unblock(player);
            // upgrade done
            player.send(DeviceFrames.updateDone());
        });
    }

    /** Perl: the loop of upgradeFirmware_SDK5 — the parts, the progress bar after each 40th */
    private Result transfer(Player player, Resource file, String line) {
        try (InputStream in = file.getInputStream()) {
            long size = file.contentLength();
            long sent = 0;
            double lastFraction = -1;
            byte[] buffer = new byte[PART];
            int read;
            while ((read = in.readNBytes(buffer, 0, PART)) > 0) {
                if (!player.connected()) {
                    LOGGER.warn("{}: disconnected while updating its firmware", player.id());
                    return Result.DISCONNECTED;
                }
                player.send(DeviceFrames.updateData(read == PART ? buffer.clone() : Arrays.copyOf(buffer, read)));
                sent += read;
                double fraction = (double) sent / size;
                if (fraction - lastFraction > PROGRESS_STEP) {
                    waitWhileQueued(player.connection());
                    mailboxes.of(player.id()).post(() -> showProgress(player, line, fraction));
                    lastFraction = fraction;
                }
            }
            LOGGER.info("{}: firmware sent, {} bytes", player.id(), sent);
            return Result.SENT;
        } catch (IOException e) {
            LOGGER.warn("{}: upgrade failed: {}", player.id(), e.getMessage());
            return Result.FAILED;
        }
    }

    private static void waitWhileQueued(DeviceConnection connection) {
        if (connection == null) return;
        try {
            while (connection.isOpen() && connection.queuedBytes() > MAX_QUEUED) Thread.sleep(20);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Perl: showBriefly the line and the progress bar, the width of the display; nothing to SqueezePlay (jive undef) */
    private void showProgress(Player player, String line, double fraction) {
        Display.of(player).ifPresent(display -> display.showBriefly(Lines.builder()
                .line0(line)
                .line1(display.symbols(display.progressBar(display.displayWidth(), fraction, false)))
                .fonts(FONTS)
                .build(), Brief.of(Duration.ZERO).withPopup(Popup.NONE)));
    }

    /** Perl: FIRMWARE_MISSING with FIRMWARE_MISSING_DESC, blocking, scrolled to its end */
    private void showMissing(Player player, Runnable done) {
        Display.of(player).ifPresent((Display display) -> display.showBriefly(Lines.builder()
                .line0(translations.text("FIRMWARE_MISSING"))
                .line1(translations.text("FIRMWARE_MISSING_DESC"))
                .build(), Brief.of(Duration.ZERO).withBlockUpdate(true).withScrollToEnd(true).withDone(done)));
    }
}
