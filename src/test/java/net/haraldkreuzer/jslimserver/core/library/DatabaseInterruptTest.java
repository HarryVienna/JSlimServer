package net.haraldkreuzer.jslimserver.core.library;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A thread interrupted while H2 reads its file (a request cancelled, a CLI connection closed, a player mailbox shut
 * down): with the default file system the FileChannel closes for the whole database and every later query fails
 * until a restart. The library database therefore uses async: (application.yml).
 */
class DatabaseInterruptTest {

    private static final int ROWS = 20_000;

    /** a database with enough rows that a query reads pages from the file, opened anew (nothing in the cache) */
    private static String database(Path dir, String fileSystem) throws SQLException {
        String url = "jdbc:h2:" + fileSystem + dir.resolve("library") + ";NON_KEYWORDS=VALUE";
        try (Connection c = DriverManager.getConnection(url, "sa", ""); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE tracks(id INT PRIMARY KEY, title VARCHAR(200))");
            s.execute("INSERT INTO tracks SELECT X, REPEAT('title ', 20) || X FROM SYSTEM_RANGE(1, " + ROWS + ")");
            s.execute("SHUTDOWN");
        }
        return url;
    }

    private static int count(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT COUNT(title) FROM tracks")) {
            r.next();
            return r.getInt(1);
        }
    }

    /** the query of an interrupted thread; the flag is cleared afterwards, as a new request would start */
    private static void queryInterrupted(Connection c) {
        Thread.currentThread().interrupt();
        try {
            count(c);
        } catch (SQLException ignored) {
            // the interrupted query itself may fail; what matters is the next one
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void async_anInterruptedQuery_leavesTheDatabaseWorking(@TempDir Path dir) throws SQLException {
        String url = database(dir, "async:");
        try (Connection c = DriverManager.getConnection(url, "sa", "")) {
            queryInterrupted(c);

            assertThat(count(c)).isEqualTo(ROWS);
        }
    }

    /** the failure the async: file system avoids — if H2 ever stops failing here, async: may no longer be needed */
    @Test
    void defaultFileSystem_anInterruptedQuery_closesTheDatabase(@TempDir Path dir) throws SQLException {
        String url = database(dir, "file:");
        try (Connection c = DriverManager.getConnection(url, "sa", "")) {
            queryInterrupted(c);

            assertThatThrownBy(() -> count(c)).isInstanceOf(SQLException.class);
        }
    }
}
