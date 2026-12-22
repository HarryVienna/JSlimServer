package net.haraldkreuzer.jslimserver.core.library;

import jakarta.annotation.PreDestroy;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * The library database: its schema is the Flyway migrations in db/migration.
 * <p>
 * A database from before Flyway (made by Hibernate's ddl-auto, so with tables but without flyway_schema_history) is
 * rebuilt once: everything dropped, then migrated. It holds only what the scan makes; the empty library makes
 * the scan run at the start (Perl checkDataSource, LibraryScanner).
 */
@Configuration
public class LibraryDatabaseConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(LibraryDatabaseConfig.class);

    private final DataSourceProperties database;

    public LibraryDatabaseConfig(DataSourceProperties database) {
        this.database = database;
    }

    /**
     * Closes the database and rewrites its file without the space of old data: H2 does not give it back by itself, the
     * file only grows. Runs when nothing uses the database any more: Hibernate and JdbcTemplate wait for the migration
     * at the start, which needs this configuration, so Spring closes them before it.
     */
    @PreDestroy
    void compact() {
        long start = System.nanoTime();
        // a connection of its own: the pool uses the one it gets back, H2 would log that as an error (trace.db)
        try (Connection c = DriverManager.getConnection(database.determineUrl(), database.determineUsername(),
                database.determinePassword()); Statement s = c.createStatement()) {
            s.execute("SHUTDOWN COMPACT");
            LOGGER.info("Database closed and compacted in {} ms", (System.nanoTime() - start) / 1_000_000);
        } catch (SQLException e) {
            LOGGER.warn("The database was not compacted: {}", e.toString());
        }
    }

    @Bean
    public FlywayMigrationStrategy rebuildDatabasesFromBeforeFlyway() {
        return flyway -> {
            if (fromBeforeFlyway(flyway)) {
                LOGGER.warn("The library database has no Flyway history (made before the migrations): rebuilding it,"
                        + " the library is scanned anew");
                drop(flyway);
            }
            flyway.migrate();
        };
    }

    /** Tables, but no history table */
    private static boolean fromBeforeFlyway(Flyway flyway) {
        String history = flyway.getConfiguration().getTable();
        try (Connection c = flyway.getConfiguration().getDataSource().getConnection();
             ResultSet tables = c.getMetaData().getTables(null, "PUBLIC", "%", new String[]{"TABLE"})) {
            boolean any = false;
            while (tables.next()) {
                if (tables.getString("TABLE_NAME").equalsIgnoreCase(history)) return false;
                any = true;
            }
            return any;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read the tables of the library database", e);
        }
    }

    private static void drop(Flyway flyway) {
        try (Connection c = flyway.getConfiguration().getDataSource().getConnection();
             Statement s = c.createStatement()) {
            s.execute("DROP ALL OBJECTS");
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot rebuild the library database", e);
        }
    }
}
