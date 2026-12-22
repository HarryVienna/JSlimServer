package net.haraldkreuzer.jslimserver.core.firmware;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a player needs another firmware and which file it gets (Perl: Squeezebox::needsUpgrade for the SlimProto
 * players, Slim::Utils::Firmware url and need_upgrade for SqueezePlay).
 */
@Component
public class Firmware {

    private static final Logger LOGGER = LoggerFactory.getLogger(Firmware.class);

    /** Perl: needsUpgrade — "from1..from2 to" */
    private static final Pattern RANGE = Pattern.compile("^(\\d+)\\s*\\.\\.\\s*(\\d+)\\s+(\\d+)\\s*$");
    /** Perl: needsUpgrade — "from to" */
    private static final Pattern SINGLE = Pattern.compile("^(\\d+)\\s+(\\d+)\\s*$");
    /** Perl: needsUpgrade — "* to", the version for a firmware from the future */
    private static final Pattern DEFAULT = Pattern.compile("^\\*\\s+(\\d+)\\s*$");
    private static final Pattern COMMENT = Pattern.compile("^\\s*(#.*)?$");
    /** Perl: Slim::Utils::Firmware — "7.7.3 r16676", the version and revision of a SqueezePlay firmware */
    private static final Pattern SQUEEZEPLAY_VERSION = Pattern.compile("^([^ ]+)\\sr(\\d+)");

    /** What a SlimProto player's firmware needs (Perl: the result of needsUpgrade and its message) */
    public sealed interface Decision {
        /** Up to date, or no upgrade known for its model and revision */
        record None() implements Decision {}

        /** Perl: "could be upgraded to v. $to if the file existed" — the server shows FIRMWARE_MISSING */
        record Missing(int to) implements Decision {}

        /** Perl: "requires upgrade to $to" */
        record Upgrade(int to, Resource file) implements Decision {}
    }

    /** A SqueezePlay firmware of the server (Perl: $firmwares->{$model}) */
    public record SqueezePlayFirmware(String version, int revision, Resource file) {

        /** Perl: url — served by the server at /firmware/&lt;name&gt; */
        public String path() {
            return "/firmware/" + file.getFilename();
        }
    }

    private final FirmwareFiles files;

    public Firmware(FirmwareFiles files) {
        this.files = files;
    }

    // =================================================================================================================
    // SlimProto players — Perl: Squeezebox::needsUpgrade
    // =================================================================================================================

    /** Perl: $client->needsUpgrade — for a player that updates by SlimProto; None for the others */
    public Decision decision(Player player) {
        if (!player.profile().has(DeviceProfile.Feature.FIRMWARE_UPGRADE)) return new Decision.None();
        return decision(player.profile().model(), revision(player.revision()));
    }

    /**
     * Perl: needsUpgrade — the revision of the version file ({@link #target}); the same revision needs nothing; else
     * the file {@code <model>_<to>.bin}
     */
    public Decision decision(String model, int from) {
        OptionalInt target = target(model, from);
        if (target.isEmpty() || target.getAsInt() == from) return new Decision.None();
        int to = target.getAsInt();
        Optional<Resource> file = file(model, to);
        if (file.isEmpty()) {
            LOGGER.info("{} v. {} could be upgraded to v. {} if the file existed.", model, from, to);
            return new Decision.Missing(to);
        }
        LOGGER.info("{} v. {} requires upgrade to {}", model, from, to);
        return new Decision.Upgrade(to, file.get());
    }

    /**
     * The step of an update that goes through another revision (Perl: the Boom's "(1 of 2)" on the way to 30 and
     * "(2 of 2)" from 30 — here from the version file: the target needs another update, or the revision is the target
     * of older ones); empty for an update in one step
     */
    public OptionalInt step(String model, int from, int to) {
        OptionalInt next = target(model, to);
        if (next.isPresent() && next.getAsInt() != to) return OptionalInt.of(1);
        for (int older = 1; older < from; older++) {
            if (target(model, older).orElse(-1) == from) return OptionalInt.of(2);
        }
        return OptionalInt.empty();
    }

    /**
     * Perl: needsUpgrade — the revision {@code <model>.version} names for this one: the first line that is not a
     * comment decides — a range or a revision that is not this one is skipped, "* to" (the default for a firmware from
     * the future) ends the search as does a line it cannot read; empty if none
     */
    OptionalInt target(String model, int from) {
        if (from <= 0) return OptionalInt.empty();
        Optional<List<String>> lines = files.lines(model + ".version");
        if (lines.isEmpty()) {
            LOGGER.warn("can't open {}.version in {}", model, files.location());
            return OptionalInt.empty();
        }
        Integer to = null;
        Integer fallback = null;
        for (String line : lines.get()) {
            if (COMMENT.matcher(line).matches()) continue;
            Matcher m;
            if ((m = RANGE.matcher(line)).matches()) {
                if (from < Integer.parseInt(m.group(1)) || from > Integer.parseInt(m.group(2))) continue;
                to = Integer.parseInt(m.group(3));
            } else if ((m = SINGLE.matcher(line)).matches()) {
                if (Integer.parseInt(m.group(1)) != from) continue;
                to = Integer.parseInt(m.group(2));
            } else if ((m = DEFAULT.matcher(line)).matches()) {
                fallback = Integer.parseInt(m.group(1));
            } else {
                LOGGER.error("Garbage in {}.version: {}", model, line);
            }
            break;
        }
        if (to != null) return OptionalInt.of(to);
        // use the default value in case we need to go back from the future
        if (fallback != null && fallback != 0) return OptionalInt.of(fallback);
        LOGGER.debug("No upgrades found for {} v. {}", model, from);
        return OptionalInt.empty();
    }

    /** Perl: upgradeFirmware — the image {@code <model>_<revision>.bin} */
    public Optional<Resource> file(String model, int revision) {
        return files.file(model + "_" + revision + ".bin");
    }

    /** The revision of a SlimProto player (its HELO); 0 if it is none */
    static int revision(String revision) {
        if (revision == null) return 0;
        try {
            return Integer.parseInt(revision.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // =================================================================================================================
    // SqueezePlay — Perl: Slim::Utils::Firmware
    // =================================================================================================================

    /**
     * Perl: Slim::Utils::Firmware init_firmware_download, get_fw_locally — custom.&lt;model&gt;.version with
     * custom.&lt;model&gt;.bin first, else &lt;model&gt;.version ("7.7.3 r16676") with
     * &lt;model&gt;_7.7.3_r16676.bin. Nothing for the desktop SqueezePlay.
     */
    public Optional<SqueezePlayFirmware> squeezePlay(String model) {
        if (model == null || model.equals("squeezeplay")) return Optional.empty();
        Optional<SqueezePlayFirmware> custom = files.file("custom." + model + ".bin")
                .flatMap(bin -> version(files.lines("custom." + model + ".version"))
                        .map(v -> new SqueezePlayFirmware(v.version(), v.revision(), bin)));
        if (custom.isPresent()) return custom;
        return version(files.lines(model + ".version")).flatMap(v ->
                files.file(model + "_" + v.version() + "_r" + v.revision() + ".bin")
                        .map(bin -> new SqueezePlayFirmware(v.version(), v.revision(), bin)));
    }

    /**
     * Perl: Slim::Web::Pages addRawDownload("^firmware/${model}.*\.bin", $fw_file) — the file a player gets for a
     * name under /firmware/: the SqueezePlay firmware of the model the name begins with (custom.&lt;model&gt;.bin for
     * a custom one); empty for any other name
     */
    public Optional<Resource> squeezePlayFile(String name) {
        if (name == null || !name.endsWith(".bin")) return Optional.empty();
        String model = name.startsWith("custom.") ? name.substring("custom.".length(), name.length() - ".bin".length())
                : name.split("[_.]", 2)[0];
        return squeezePlay(model).map(SqueezePlayFirmware::file);
    }

    /**
     * Perl: Slim::Utils::Firmware need_upgrade — with a firmware in the folder: another version, or an older revision
     * (a newer one keeps its firmware); false for a version it cannot read
     */
    public boolean squeezePlayNeedsUpgrade(String current, String model) {
        Optional<SqueezePlayFirmware> firmware = squeezePlay(model);
        if (firmware.isEmpty() || current == null) return false;
        Matcher m = SQUEEZEPLAY_VERSION.matcher(current);
        if (!m.find()) {
            LOGGER.error("{} sent invalid current version: {}", model, current);
            return false;
        }
        return !firmware.get().version().equals(m.group(1))
                || firmware.get().revision() > Integer.parseInt(m.group(2));
    }

    /** The Firmware= of a SqueezePlay's HELO (Perl: Slim::Utils::Firmware — the first line of a .version file) */
    private record Version(String version, int revision) {}

    private static Optional<Version> version(Optional<List<String>> lines) {
        return lines.filter(l -> !l.isEmpty()).flatMap(l -> {
            Matcher m = SQUEEZEPLAY_VERSION.matcher(l.getFirst());
            return m.find() ? Optional.of(new Version(m.group(1), Integer.parseInt(m.group(2)))) : Optional.empty();
        });
    }
}
