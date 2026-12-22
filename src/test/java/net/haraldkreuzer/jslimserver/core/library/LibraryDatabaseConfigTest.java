package net.haraldkreuzer.jslimserver.core.library;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/** The library database from the migrations; one from before Flyway rebuilt */
class LibraryDatabaseConfigTest {

    private static Flyway flyway(String url) {
        return Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").load();
    }

    private static int count(String url, String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(url, "sa", "");
             Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            r.next();
            return r.getInt(1);
        }
    }

    @Test
    void aDatabaseFromBeforeFlyway_isRebuilt() throws SQLException {
        String url = "jdbc:h2:mem:old;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE";
        try (Connection c = DriverManager.getConnection(url, "sa", ""); Statement s = c.createStatement()) {
            // what ddl-auto left: a table of the old schema with a row
            s.execute("create table progress (id bigint primary key, name varchar(255))");
            s.execute("insert into progress values (1, 'importer')");
        }
        new LibraryDatabaseConfig(null).rebuildDatabasesFromBeforeFlyway().migrate(flyway(url));

        assertThat(count(url, "select count(*) from information_schema.tables where table_name = 'PROGRESS'")).isZero();
        assertThat(count(url, "select count(*) from tracks")).isZero();
        assertThat(count(url, "select count(*) from \"flyway_schema_history\" where \"success\"")).isPositive();
    }

    @Test
    void atTheEnd_theSpaceOfOldDataIsGivenBack_andTheDataStays(@TempDir Path folder) throws SQLException, IOException {
        String url = "jdbc:h2:" + folder.resolve("library") + ";NON_KEYWORDS=VALUE";
        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(url);
        database.setUsername("sa");
        database.setPassword("");
        Path file = folder.resolve("library.mv.db");
        long before;
        try (Connection c = DriverManager.getConnection(url, "sa", ""); Statement s = c.createStatement()) {
            flyway(url).migrate();
            s.execute("insert into genres (name) values ('Rock')");
            s.execute("create table old as select x, random_uuid() || space(2000) as text from system_range(1, 5000)");
            s.execute("checkpoint sync");
            s.execute("drop table old");
            s.execute("checkpoint sync");
            before = Files.size(file);
        }

        new LibraryDatabaseConfig(database).compact();
        assertThat(folder.resolve("library.trace.db")).doesNotExist();
        assertThat(Files.size(file)).isLessThan(before / 4);
        assertThat(count(url, "select count(*) from genres")).isEqualTo(1);
    }

    @Test
    void aMigratedDatabase_keepsItsData() throws SQLException {
        String url = "jdbc:h2:mem:migrated;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE";
        var strategy = new LibraryDatabaseConfig(null).rebuildDatabasesFromBeforeFlyway();
        strategy.migrate(flyway(url));
        try (Connection c = DriverManager.getConnection(url, "sa", ""); Statement s = c.createStatement()) {
            s.execute("insert into genres (name) values ('Rock')");
        }
        strategy.migrate(flyway(url));
        assertThat(count(url, "select count(*) from genres")).isEqualTo(1);
    }
}
