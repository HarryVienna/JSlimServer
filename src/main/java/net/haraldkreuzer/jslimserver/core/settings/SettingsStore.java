package net.haraldkreuzer.jslimserver.core.settings;

import jakarta.annotation.PreDestroy;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * The settings of all areas — server, players, the plugins — loaded, checked, stored and reported alike. Replaces Perl's Slim::Utils::Prefs.
 * <ul>
 *   <li>Reading is free from any thread: the records are immutable, each area (and player) has one reference.</li>
 *   <li>A change is checked first (Bean Validation): {@code tryUpdate} refuses an invalid record with
 *       {@link SettingsValues.Outcome.Invalid} (the problems by the path of the field) before anything is stored or
 *       reported; {@code update}, a change of the code that cannot be invalid, fails with an
 *       IllegalStateException. A change to an equal record does nothing.</li>
 *   <li>After a change a {@link SettingsChanged.Global} or {@link SettingsChanged.PerPlayer} with the old and
 *       the new value is published, on the thread of the change. A player's settings are changed only in its
 *       mailbox; core.player takes care of that, the store knows no mailbox.</li>
 *   <li>The file of an area is written after one second without a further change, and at once on shutdown.</li>
 *   <li>An area without a file starts with its defaults, and they are written at once — after the first start every
 *       area has its file (and the server a stable id).</li>
 * </ul>
 * A player's settings are opened when the player is known, because their defaults depend on its device.
 */
@Component
public class SettingsStore {

    private static final Logger log = LoggerFactory.getLogger(SettingsStore.class);

    /** The quiet time after a change before the file is written. */
    static final Duration QUIET = Duration.ofSeconds(1);

    private final Path prefsDir;
    private final Validator validator;
    private final ApplicationEventPublisher events;
    private final SettingsFiles files;
    private final Map<Path, Entry<?>> entries = new ConcurrentHashMap<>();
    private final ScheduledThreadPoolExecutor writer =
            new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().name("settings-writer").factory());

    public SettingsStore(@Value("${jslimserver.prefs-dir}") Path prefsDir, Validator validator,
                         ApplicationEventPublisher events) {
        this.prefsDir = prefsDir;
        this.validator = validator;
        this.events = events;
        this.files = new SettingsFiles(validator);
        writer.setRemoveOnCancelPolicy(true);     // a slider's 30 steps leave no 29 cancelled writes behind
    }

    /** The folder of the settings files (Perl: Slim::Utils::Prefs::dir()) */
    public Path directory() {
        return prefsDir.toAbsolutePath().normalize();
    }

    // =================================================================================================================
    // Server and plugins
    // =================================================================================================================

    public <T extends Record> T get(SettingsArea.Global<T> area) {
        return global(area).value.get();
    }

    /** Changes the settings of the area; the new value, or the old one if the change made no difference. */
    public <T extends Record> T update(SettingsArea.Global<T> area, UnaryOperator<T> change) {
        return tryUpdate(area, always(change)).orElseThrow();
    }

    /**
     * Changes the settings of the area with a change that may be refused (the values of a client): it is computed on
     * the settings as they are when the store takes them, so a change of another field meanwhile stays. Refused,
     * nothing is stored. Valid with the new value (the old one if nothing changed), or the problems.
     */
    public <T extends Record> SettingsValues.Outcome<T> tryUpdate(SettingsArea.Global<T> area,
                                                                Function<T, SettingsValues.Outcome<T>> change) {
        Entry<T> entry = global(area);
        Attempt<T> done = attempt(entry, change);
        if (done instanceof Attempt.Changed<T>(T before, T after))
            events.publishEvent(new SettingsChanged.Global<>(area, before, after));
        return done.outcome();
    }

    private <T extends Record> Entry<T> global(SettingsArea.Global<T> area) {
        Path file = globalFile(prefsDir, area);
        return entry(area, file, () -> new Entry<>(area, null, file, load(area, file, area.defaults(), null)));
    }

    /** The file of the server's or a plugin's settings: {@code <id>.yaml} */
    private static Path globalFile(Path prefsDir, SettingsArea.Global<?> area) {
        return prefsDir.resolve(area.id() + ".yaml");
    }

    /**
     * The settings of an area as the store loads them, read before the store exists: for the conditions of the
     * plugins, which are evaluated while the beans are declared (ConditionalOnPlugin), so that they and the store see
     * the same values. Only reads — a file missing keys is written by the store. Builds its own validator: there are
     * no beans yet.
     */
    public static <T extends Record> T loadBeforeStart(Path prefsDir, SettingsArea.Global<T> area) {
        try (ValidatorFactory validation = Validation.buildDefaultValidatorFactory()) {
            return new SettingsFiles(validation.getValidator())
                    .load(globalFile(prefsDir, area), area.type(), area.defaults(), null);
        }
    }

    // =================================================================================================================
    // Players
    // =================================================================================================================

    /**
     * Loads the settings of the player over the defaults of its device, once; a second call returns the current
     * value. Before this the player's settings cannot be read or changed.
     */
    public <T extends Record> T open(SettingsArea.PerPlayer<T> area, PlayerId player, DeviceProfile device) {
        Path file = playerFile(area, player);
        T defaults = area.defaults().apply(device);
        return entry(area, file, () -> new Entry<>(area, player, file, load(area, file, defaults, player))).value.get();
    }

    public <T extends Record> T get(SettingsArea.PerPlayer<T> area, PlayerId player) {
        return opened(area, player).value.get();
    }

    /** Changes the settings of the player — only from its mailbox; the new value, or the old one if nothing changed. */
    public <T extends Record> T update(SettingsArea.PerPlayer<T> area, PlayerId player, UnaryOperator<T> change) {
        return tryUpdate(area, player, always(change)).orElseThrow();
    }

    /** {@link #tryUpdate(SettingsArea.Global, Function)} for the settings of a player — only from its mailbox */
    public <T extends Record> SettingsValues.Outcome<T> tryUpdate(SettingsArea.PerPlayer<T> area, PlayerId player,
                                                                Function<T, SettingsValues.Outcome<T>> change) {
        Entry<T> entry = opened(area, player);
        Attempt<T> done = attempt(entry, change);
        if (done instanceof Attempt.Changed<T>(T before, T after))
            events.publishEvent(new SettingsChanged.PerPlayer<>(player, area, before, after));
        return done.outcome();
    }

    /** a change that is never refused */
    private static <T extends Record> Function<T, SettingsValues.Outcome<T>> always(UnaryOperator<T> change) {
        return before -> new SettingsValues.Outcome.Valid<>(change.apply(before));
    }

    /** Perl: client forget — drops the player's settings and deletes their folder, plugins' files included. */
    public void forget(PlayerId player) {
        List<Entry<?>> forgotten = entries.values().stream().filter(e -> player.equals(e.player)).toList();
        forgotten.forEach(entry -> {
            entries.remove(entry.file, entry);
            ScheduledFuture<?> pending = entry.pending.getAndSet(null);
            if (pending != null) pending.cancel(false);
        });
        // on the writer thread, after a write that may be running just now
        try {
            writer.submit(() -> deleteFolder(playerFolder(player))).get();
        } catch (ExecutionException e) {
            log.error("Settings of {}: not deleted", player, e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private <T extends Record> Entry<T> opened(SettingsArea.PerPlayer<T> area, PlayerId player) {
        Entry<?> entry = entries.get(playerFile(area, player));
        if (entry == null) throw new IllegalStateException("settings " + area.id() + " of " + player + " not open");
        return checked(entry, area);
    }

    /** The folder of the player: one file per area, {@code players/<player>/<id>.yaml} */
    private Path playerFolder(PlayerId player) {
        return prefsDir.resolve("players").resolve(player.fileName());
    }

    private Path playerFile(SettingsArea.PerPlayer<?> area, PlayerId player) {
        return playerFolder(player).resolve(area.id() + ".yaml");
    }

    // =================================================================================================================
    // Changing and writing
    // =================================================================================================================

    /** The file over the defaults; without a file the defaults, written at once — and so a file missing keys. */
    private <T extends Record> T load(SettingsArea<T> area, Path file, T defaults, PlayerId player) {
        T value = defaults;
        if (Files.exists(file)) {
            value = files.load(file, area.type(), defaults, player);
            if (!files.lacksKeys(file, area.type(), player)) return value;
            log.info("Settings {}: keys missing, written with their defaults", file);
        }
        try {
            files.write(file, value, player);
        } catch (IOException e) {
            log.error("Settings {}: not written", file, e);
        }
        return value;
    }

    private <T extends Record> Entry<T> entry(SettingsArea<T> area, Path file, Supplier<Entry<T>> load) {
        return checked(entries.computeIfAbsent(file, f -> load.get()), area);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Record> Entry<T> checked(Entry<?> entry, SettingsArea<T> area) {
        if (!entry.area.equals(area))
            throw new IllegalStateException("two settings areas share the file " + entry.file);
        return (Entry<T>) entry;
    }

    /**
     * Sets the changed record, unless the change is refused or it is equal to the old one. The change is computed again
     * on the newer settings if another one came first.
     */
    private <T extends Record> Attempt<T> attempt(Entry<T> entry, Function<T, SettingsValues.Outcome<T>> change) {
        while (true) {
            T before = entry.value.get();
            T after;
            switch (Objects.requireNonNull(change.apply(before), "changed settings")) {
                case SettingsValues.Outcome.Invalid<T> invalid -> {
                    return new Attempt.Refused<>(invalid);
                }
                case SettingsValues.Outcome.Valid<T> valid -> after = Objects.requireNonNull(valid.value(),
                        "changed settings");
            }
            if (after.equals(before)) return new Attempt.Unchanged<>(before);
            SettingsFiles.nullComponent(after).ifPresent(path -> {
                throw new IllegalArgumentException("settings " + entry.area.id() + ": " + path + " holds a null");
            });
            Set<ConstraintViolation<T>> violations = validator.validate(after);
            if (!violations.isEmpty())
                return new Attempt.Refused<>(new SettingsValues.Outcome.Invalid<>(
                        SettingsValues.violationsByPath(violations)));
            if (entry.value.compareAndSet(before, after)) {
                scheduleWrite(entry);
                return new Attempt.Changed<>(before, after);
            }
        }
    }

    private void scheduleWrite(Entry<?> entry) {
        ScheduledFuture<?> next = writer.schedule(() -> write(entry), QUIET.toMillis(), TimeUnit.MILLISECONDS);
        ScheduledFuture<?> previous = entry.pending.getAndSet(next);
        if (previous != null) previous.cancel(false);
    }

    private void write(Entry<?> entry) {
        if (entries.get(entry.file) != entry) return;       // forgotten meanwhile
        try {
            files.write(entry.file, entry.value.get(), entry.player);
        } catch (IOException e) {
            log.error("Settings {}: not written", entry.file, e);
        }
    }

    private static void deleteFolder(Path folder) {
        if (!Files.isDirectory(folder)) return;
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException e) {
            log.error("Settings {}: not deleted", folder, e);
        }
    }

    /** Writes what is still waiting for its quiet time, at once. */
    @PreDestroy
    public void close() {
        for (Entry<?> entry : entries.values()) {
            ScheduledFuture<?> pending = entry.pending.getAndSet(null);
            if (pending != null && pending.cancel(false)) writer.execute(() -> write(entry));
        }
        writer.shutdown();
        try {
            if (!writer.awaitTermination(10, TimeUnit.SECONDS)) log.error("Settings: not all written on shutdown");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The settings of one area (and player): the current value and the write waiting for its quiet time. */
    private static final class Entry<T extends Record> {
        final SettingsArea<T> area;
        final PlayerId player;          // null for the server and the plugins
        final Path file;
        final AtomicReference<T> value;
        final AtomicReference<ScheduledFuture<?>> pending = new AtomicReference<>();

        Entry(SettingsArea<T> area, PlayerId player, Path file, T value) {
            this.area = area;
            this.player = player;
            this.file = file;
            this.value = new AtomicReference<>(value);
        }
    }

    /** What became of a change: stored, equal to the settings, or refused */
    private sealed interface Attempt<T> {
        SettingsValues.Outcome<T> outcome();

        record Changed<T>(T before, T after) implements Attempt<T> {
            @Override
            public SettingsValues.Outcome<T> outcome() {
                return new SettingsValues.Outcome.Valid<>(after);
            }
        }

        record Unchanged<T>(T value) implements Attempt<T> {
            @Override
            public SettingsValues.Outcome<T> outcome() {
                return new SettingsValues.Outcome.Valid<>(value);
            }
        }

        record Refused<T>(SettingsValues.Outcome.Invalid<T> outcome) implements Attempt<T> {
        }
    }
}
