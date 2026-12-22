package net.haraldkreuzer.jslimserver.plugins.monitor;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.StorageMount;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.StorageSnapshot;

import java.io.IOException;
import java.nio.file.FileStore;
    import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Inspects JSlimServer's database size and unique filesystem mounts (music library & data directory),
 * cached for 60 seconds so periodic 2-second sampling never causes disk churn.
 */
final class StorageInspector {

    private static final Duration REFRESH_INTERVAL = Duration.ofSeconds(60);

    private final Path databaseDir;
    private final SettingsStore settingsStore;
    private Instant lastRefreshed = Instant.EPOCH;
    private StorageSnapshot cached = new StorageSnapshot(0L, List.of());

    StorageInspector(Path databaseDir, SettingsStore settingsStore) {
        this.databaseDir = databaseDir;
        this.settingsStore = settingsStore;
    }

    synchronized StorageSnapshot inspect(Instant now) {
        if (Duration.between(lastRefreshed, now).compareTo(REFRESH_INTERVAL) < 0 && lastRefreshed != Instant.EPOCH) {
            return cached;
        }
        cached = new StorageSnapshot(databaseBytes(), inspectMounts());
        lastRefreshed = now;
        return cached;
    }

    /** All files of the database directory: the database with its lock and trace */
    private long databaseBytes() {
        if (databaseDir == null || !Files.isDirectory(databaseDir)) return 0L;
        try (Stream<Path> files = Files.list(databaseDir)) {
            return files.mapToLong(StorageInspector::size).sum();
        } catch (IOException e) {
            return 0L;
        }
    }

    /** 0 for a file that is gone meanwhile (the lock) */
    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 0L;
        }
    }

    private List<StorageMount> inspectMounts() {
        List<StorageMount> mounts = new ArrayList<>();
        Set<FileStore> seenStores = new HashSet<>();

        LibrarySettings library = settingsStore.get(LibrarySettings.AREA);
        if (library != null && library.library() != null) {
            for (Path folder : library.library().folders()) {
                addMount(mounts, seenStores, "music", folder);
            }
        }
        addMount(mounts, seenStores, "db", databaseDir);
        addMount(mounts, seenStores, "prefs", settingsStore.directory());
        return mounts;
    }

    private static void addMount(List<StorageMount> mounts, Set<FileStore> seenStores, String label, Path path) {
        if (path == null) return;
        Path existing = nearestExisting(path);
        if (existing == null) return;
        try {
            FileStore store = Files.getFileStore(existing);
            if (!seenStores.add(store)) return;
            long total = Math.max(0L, store.getTotalSpace());
            long free = Math.max(0L, store.getUsableSpace());
            mounts.add(new StorageMount(label, existing.toString(), free, total));
        } catch (IOException ignored) {
            // mount unavailable
        }
    }

    private static Path nearestExisting(Path path) {
        Path current = path.toAbsolutePath().normalize();
        while (current != null && !Files.exists(current)) {
            current = current.getParent();
        }
        return current;
    }
}
