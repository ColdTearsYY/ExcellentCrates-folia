package su.nightexpress.excellentcrates.data;

import org.jetbrains.annotations.NotNull;
import su.nightexpress.nightcore.db.sql.query.type.AbstractQuery;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

/** Serial, transaction-backed SQL writer. All queued operations are ordered and failures are observable. */
public final class OrderedSqlWriteQueue implements AutoCloseable {

    private static final int MAX_ATTEMPTS = 3;
    private static final int BATCH_SIZE = 500;

    @FunctionalInterface
    public interface ConnectionProvider {
        @NotNull Connection open() throws SQLException;
    }

    @FunctionalInterface
    public interface SqlWork {
        void execute(@NotNull Connection connection) throws Exception;
    }

    private final ConnectionProvider connectionProvider;
    private final BiConsumer<String, Throwable> failureHandler;
    private final AtomicReference<Thread> writerThread;
    private final AtomicBoolean closing;
    private final ExecutorService executor;

    public OrderedSqlWriteQueue(@NotNull ConnectionProvider connectionProvider,
                                @NotNull BiConsumer<String, Throwable> failureHandler,
                                @NotNull String threadName) {
        this.connectionProvider = connectionProvider;
        this.failureHandler = failureHandler;
        this.writerThread = new AtomicReference<>();
        this.closing = new AtomicBoolean(false);
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            this.writerThread.set(thread);
            return thread;
        });
    }

    @NotNull
    public CompletableFuture<Void> submit(@NotNull String operation, @NotNull SqlWork work) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        if (this.closing.get()) {
            this.fail(operation, new IllegalStateException("SQL write queue is closing"), future);
            return future;
        }

        try {
            this.executor.execute(() -> {
                try {
                    this.runWithRetry(operation, work);
                    future.complete(null);
                }
                catch (Throwable failure) {
                    this.fail(operation, failure, future);
                }
            });
        }
        catch (RejectedExecutionException exception) {
            this.fail(operation, exception, future);
        }
        return future;
    }

    public void execute(@NotNull String operation, @NotNull SqlWork work) {
        if (Thread.currentThread() == this.writerThread.get()) {
            try {
                this.runWithRetry(operation, work);
                return;
            }
            catch (Throwable failure) {
                throw this.report(operation, failure);
            }
        }

        try {
            this.submit(operation, work).join();
        }
        catch (CompletionException exception) {
            if (exception.getCause() instanceof OrderedSqlWriteException writeException) throw writeException;
            throw this.report(operation, exception.getCause() == null ? exception : exception.getCause());
        }
    }

    public <T> void executeBatch(@NotNull String operation, @NotNull String table,
                                 @NotNull AbstractQuery<T> query, @NotNull Collection<T> entities) {
        if (query.isEmpty() || entities.isEmpty()) return;
        this.execute(operation, connection -> this.executeBatchInTransaction(connection, table, query, entities));
    }

    @NotNull
    public <T> CompletableFuture<Void> submitBatch(@NotNull String operation, @NotNull String table,
                                                    @NotNull AbstractQuery<T> query, @NotNull Collection<T> entities) {
        if (query.isEmpty() || entities.isEmpty()) return CompletableFuture.completedFuture(null);
        return this.submit(operation, connection -> this.executeBatchInTransaction(connection, table, query, entities));
    }

    private <T> void executeBatchInTransaction(@NotNull Connection connection, @NotNull String table,
                                                @NotNull AbstractQuery<T> query, @NotNull Collection<T> entities) throws SQLException {
        String sql = query.createSQL(table);
        try (var statement = connection.prepareStatement(sql)) {
            int queued = 0;
            for (T entity : entities) {
                query.onExecute(statement, entity);
                statement.addBatch();
                if (++queued >= BATCH_SIZE) {
                    this.executeCurrentBatch(statement);
                    queued = 0;
                }
            }
            if (queued > 0) this.executeCurrentBatch(statement);
        }
    }

    private void executeCurrentBatch(@NotNull java.sql.PreparedStatement statement) throws SQLException {
        for (int result : statement.executeBatch()) {
            if (result == Statement.EXECUTE_FAILED) {
                throw new SQLException("Database reported EXECUTE_FAILED for a batched write");
            }
        }
        statement.clearBatch();
    }

    private void runWithRetry(@NotNull String operation, @NotNull SqlWork work) throws Exception {
        SQLException lastSqlException = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try (Connection connection = this.connectionProvider.open()) {
                connection.setAutoCommit(false);
                try {
                    work.execute(connection);
                    connection.commit();
                    return;
                }
                catch (Throwable failure) {
                    try {
                        connection.rollback();
                    }
                    catch (SQLException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                    if (failure instanceof SQLException sqlException) throw sqlException;
                    if (failure instanceof RuntimeException runtimeException) throw runtimeException;
                    if (failure instanceof Error error) throw error;
                    throw new IllegalStateException("SQL operation failed: " + operation, failure);
                }
            }
            catch (SQLException exception) {
                lastSqlException = exception;
                if (attempt == MAX_ATTEMPTS) break;
                try {
                    Thread.sleep(100L * attempt);
                }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    exception.addSuppressed(interrupted);
                    throw exception;
                }
            }
        }
        throw new SQLException("SQL operation '" + operation + "' failed after " + MAX_ATTEMPTS + " attempts", lastSqlException);
    }

    private void fail(@NotNull String operation, @NotNull Throwable failure, @NotNull CompletableFuture<Void> future) {
        future.completeExceptionally(this.report(operation, failure));
    }

    @NotNull
    private OrderedSqlWriteException report(@NotNull String operation, @NotNull Throwable failure) {
        OrderedSqlWriteException result = failure instanceof OrderedSqlWriteException writeException
            ? writeException
            : new OrderedSqlWriteException(operation, failure);
        try {
            this.failureHandler.accept(operation, result);
        }
        catch (RuntimeException ignored) {
            result.addSuppressed(ignored);
        }
        return result;
    }

    /** Stops accepting writes and waits for all already-enqueued transactions to finish. */
    public boolean shutdownAndAwait(@NotNull Duration timeout) {
        this.closing.set(true);
        this.executor.shutdown();
        if (Thread.currentThread() == this.writerThread.get()) return false;
        try {
            return this.executor.awaitTermination(Math.max(1L, timeout.toMillis()), TimeUnit.MILLISECONDS);
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            // Do not cancel queued work: its futures must complete, and the connector must remain open
            // until the writer drains or the owner explicitly elects to abandon shutdown.
            return false;
        }
    }

    @Override
    public void close() {
        if (!this.shutdownAndAwait(Duration.ofSeconds(30))) {
            throw new IllegalStateException("Timed out waiting for SQL writes to drain");
        }
    }

    public static final class OrderedSqlWriteException extends RuntimeException {
        public OrderedSqlWriteException(@NotNull String operation, @NotNull Throwable cause) {
            super("SQL write '" + operation + "' failed", cause);
        }
    }
}
