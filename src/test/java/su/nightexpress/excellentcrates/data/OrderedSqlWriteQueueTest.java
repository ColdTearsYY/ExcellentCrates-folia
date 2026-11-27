package su.nightexpress.excellentcrates.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import su.nightexpress.nightcore.db.sql.column.Column;
import su.nightexpress.nightcore.db.sql.column.ColumnType;
import su.nightexpress.nightcore.db.sql.query.impl.InsertQuery;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
class OrderedSqlWriteQueueTest {

    private static final Column VALUE = Column.of("value", ColumnType.STRING);

    private record Row(String value) {}

    @Test
    void batchedWritesCommitAtomicallyAgainstSqlite(@TempDir Path tempDir) throws Exception {
        String url = "jdbc:sqlite:" + tempDir.resolve("write-queue.db");
        AtomicInteger failures = new AtomicInteger();
        try (OrderedSqlWriteQueue queue = queue(url, failures)) {
            queue.execute("create test table", connection -> {
                try (var statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE `records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT, `value` TEXT NOT NULL UNIQUE)");
                }
            });

            InsertQuery<Row> insert = new InsertQuery<Row>().setValue(VALUE, Row::value);
            queue.executeBatch("insert initial row", "records", insert, List.of(new Row("existing")));

            assertThrows(OrderedSqlWriteQueue.OrderedSqlWriteException.class, () ->
                queue.executeBatch("failing batch", "records", insert, List.of(new Row("rolled-back"), new Row("existing")))
            );

            try (var connection = DriverManager.getConnection(url);
                 var statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT COUNT(*) FROM `records` WHERE `value` = 'rolled-back'")) {
                result.next();
                assertEquals(0, result.getInt(1));
            }
        }
        assertEquals(1, failures.get());
    }

    @Test
    void queuedWritesPreserveOrderAndContinueAfterFailure(@TempDir Path tempDir) throws Exception {
        String url = "jdbc:sqlite:" + tempDir.resolve("ordered-queue.db");
        AtomicInteger failures = new AtomicInteger();
        try (OrderedSqlWriteQueue queue = queue(url, failures)) {
            queue.execute("create test table", connection -> {
                try (var statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE `records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT, `value` TEXT NOT NULL)");
                }
            });

            var failed = queue.submit("write to missing table", connection -> {
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("INSERT INTO `missing` (`value`) VALUES ('bad')");
                }
            });
            var first = queue.submit("insert queued row", connection -> {
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("INSERT INTO `records` (`value`) VALUES ('first')");
                }
            });
            var second = queue.submit("update queued row", connection -> {
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("UPDATE `records` SET `value` = 'second' WHERE `value` = 'first'");
                }
            });

            assertThrows(CompletionException.class, failed::join);
            first.join();
            second.join();

            try (var connection = DriverManager.getConnection(url);
                 var statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT `value` FROM `records`")) {
                result.next();
                assertEquals("second", result.getString(1));
            }
        }
        assertEquals(1, failures.get());
    }

    @Test
    void shutdownTimeoutLeavesQueuedWritesAliveUntilTheyDrain(@TempDir Path tempDir) throws Exception {
        String url = "jdbc:sqlite:" + tempDir.resolve("shutdown-queue.db");
        OrderedSqlWriteQueue queue = queue(url, new AtomicInteger());
        CountDownLatch writerStarted = new CountDownLatch(1);
        CountDownLatch releaseWriter = new CountDownLatch(1);
        try {
            queue.execute("create shutdown test table", connection -> {
                try (var statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE `records` (`value` TEXT NOT NULL)");
                }
            });

            var active = queue.submit("blocked write", connection -> {
                writerStarted.countDown();
                if (!releaseWriter.await(10, TimeUnit.SECONDS)) throw new SQLException("test writer was not released");
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("INSERT INTO `records` (`value`) VALUES ('active')");
                }
            });
            assertTrue(writerStarted.await(5, TimeUnit.SECONDS));
            var queued = queue.submit("queued write", connection -> {
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("INSERT INTO `records` (`value`) VALUES ('queued')");
                }
            });

            assertFalse(queue.shutdownAndAwait(Duration.ofMillis(20)));
            releaseWriter.countDown();
            assertTrue(queue.shutdownAndAwait(Duration.ofSeconds(5)));
            active.join();
            queued.join();

            try (var connection = DriverManager.getConnection(url);
                 var statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT COUNT(*) FROM `records`")) {
                result.next();
                assertEquals(2, result.getInt(1));
            }
        }
        finally {
            releaseWriter.countDown();
            queue.close();
        }
    }

    private static OrderedSqlWriteQueue queue(String url, AtomicInteger failures) {
        return new OrderedSqlWriteQueue(() -> DriverManager.getConnection(url), (operation, failure) -> failures.incrementAndGet(), "ec-test-sql-writer");
    }
}
