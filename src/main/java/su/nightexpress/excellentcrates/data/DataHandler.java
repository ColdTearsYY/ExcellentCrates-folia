package su.nightexpress.excellentcrates.data;

import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.crate.reward.RewardKey;
import su.nightexpress.excellentcrates.data.crate.GlobalCrateData;
import su.nightexpress.excellentcrates.data.legacy.LegacyCrateData;
import su.nightexpress.excellentcrates.data.legacy.LegacyLimitData;
import su.nightexpress.excellentcrates.data.crate.UserCrateData;
import su.nightexpress.excellentcrates.data.serialize.UserCrateDataSerializer;
import su.nightexpress.excellentcrates.data.legacy.LegacyCrateDataSerializer;
import su.nightexpress.excellentcrates.data.legacy.LegacyLimitDataSerializer;
import su.nightexpress.excellentcrates.data.reward.RewardData;
import su.nightexpress.excellentcrates.user.CrateUser;
import su.nightexpress.nightcore.db.AbstractUserDataManager;
import su.nightexpress.nightcore.db.sql.column.Column;
import su.nightexpress.nightcore.db.sql.column.ColumnType;
import su.nightexpress.nightcore.db.sql.query.SQLQueries;
import su.nightexpress.nightcore.db.sql.query.impl.SelectQuery;
import su.nightexpress.nightcore.db.sql.query.type.ValuedQuery;
import su.nightexpress.nightcore.util.Lists;

import su.nightexpress.nightcore.db.sql.query.UserQueries;
import su.nightexpress.nightcore.db.sql.query.impl.InsertQuery;
import su.nightexpress.nightcore.db.sql.query.impl.UpdateQuery;
import su.nightexpress.nightcore.db.sql.query.type.AbstractQuery;
import su.nightexpress.nightcore.db.sql.util.SQLUtils;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Function;

public class DataHandler extends AbstractUserDataManager<CratesPlugin, CrateUser> {

    public static final Column COLUMN_KEYS         = Column.of("keys", ColumnType.STRING);
    public static final Column COLUMN_KEYS_ON_HOLD = Column.of("keysOnHold", ColumnType.STRING);
    public static final Column COLUMN_CRATE_DATA   = Column.of("crateData", ColumnType.STRING);

    public static final Column COLUMN_CRATE_ID    = Column.of("crateId", ColumnType.STRING);
    public static final Column COLUMN_REWARD_ID   = Column.of("rewardId", ColumnType.STRING);
    public static final Column COLUMN_HOLDER      = Column.of("holder", ColumnType.STRING);
    public static final Column COLUMN_AMOUNT      = Column.of("amount", ColumnType.STRING);
    public static final Column COLUMN_RESET_DATE  = Column.of("resetDate", ColumnType.STRING);

    public static final Column COLUMN_LATEST_OPENER_ID   = Column.of("latestOpenerId", ColumnType.STRING);
    public static final Column COLUMN_LATEST_OPENER_NAME = Column.of("latestOpenerName", ColumnType.STRING);
    public static final Column COLUMN_LATEST_REWARD_ID   = Column.of("latestRewardId", ColumnType.STRING);

    private final String tableRewardLimits;
    private final String tableCrateData;
    private final OrderedSqlWriteQueue writeQueue;

    public DataHandler(@NotNull CratesPlugin plugin) {
        super(plugin);
        this.tableRewardLimits = this.getTablePrefix() + "_reward_limits";
        this.tableCrateData = this.getTablePrefix() + "_crate_data";
        this.writeQueue = new OrderedSqlWriteQueue(this.connector::getConnection, (operation, failure) -> {
            this.plugin.error("Persistence operation '" + operation + "' failed: " + failure.getMessage());
            failure.printStackTrace();
        }, "ExcellentCrates-SQL-Writer");
    }

    @Override
    protected void onShutdown() {
        if (!this.writeQueue.shutdownAndAwait(Duration.ofSeconds(30))) {
            this.plugin.error("SQL writer did not drain; leaving the NightCore connector open to avoid closing it under a write.");
            throw new IllegalStateException("Timed out draining ExcellentCrates SQL writes");
        }
        super.onShutdown();
    }

    @Override
    public <T> void executeUpdate(@NotNull String table, @NotNull AbstractQuery<T> query, @NotNull T entity) {
        this.writeQueue.executeBatch("write to " + table, table, query, Collections.singletonList(entity));
    }

    @Override
    public <T> void executeUpdate(@NotNull String table, @NotNull AbstractQuery<T> query,
                                  @NotNull Collection<T> entities) {
        this.writeQueue.executeBatch("write batch to " + table, table, query, entities);
    }

    public void updateRewardLimits() {
        Column columnRewardData = Column.of("rewardData", ColumnType.STRING);
        String rewardDataTable = this.getTablePrefix() + "_reward_data";

        if (!SQLQueries.hasTable(this.connector, rewardDataTable)) return;
        if (!SQLQueries.hasColumn(this.connector, rewardDataTable, columnRewardData)) return;

        Function<ResultSet, List<RewardData>> playerLimitLoader = resultSet -> {
            try {
                UUID uuid = UUID.fromString(resultSet.getString(COLUMN_USER_ID.getName()));
                Map<String, LegacyCrateData> crateDataMap = this.gson.fromJson(resultSet.getString(COLUMN_CRATE_DATA.getName()), new TypeToken<Map<String, LegacyCrateData>>(){}.getType());

                List<RewardData> limits = new ArrayList<>();
                crateDataMap.forEach((crateId, crateData) -> {
                    crateData.getRewardDataMap().forEach((rewardId, rewardData) -> {
                        limits.add(new RewardData(crateId, rewardId, uuid.toString(), rewardData.getAmount(), rewardData.getExpireDate()));
                    });
                });
                //limits.removeIf(RewardData::isResetTime);

                return limits;
            }
            catch (SQLException exception) {
                exception.printStackTrace();
                return null;
            }
        };

        Function<ResultSet, RewardData> globalLimitLoader = resultSet -> {
            try {
                String crateId = resultSet.getString(COLUMN_CRATE_ID.getName());
                String rewardId = resultSet.getString(COLUMN_REWARD_ID.getName());
                LegacyLimitData limitData = this.gson.fromJson(resultSet.getString(columnRewardData.getName()), new TypeToken<LegacyLimitData>(){}.getType());

                return new RewardData(crateId, rewardId, crateId, limitData.getAmount(), limitData.getExpireDate());
            }
            catch (SQLException exception) {
                exception.printStackTrace();
            }
            return null;
        };

        this.select(this.tableUsers, playerLimitLoader, SelectQuery::all).forEach(limits -> {
            limits.forEach(this::insertRewardLimit);
        });

        this.select(rewardDataTable, globalLimitLoader, SelectQuery::all).forEach(this::insertRewardLimit);

        this.dropColumn(rewardDataTable, columnRewardData);
    }

    @Override
    @NotNull
    protected GsonBuilder registerAdapters(@NotNull GsonBuilder builder) {
        return builder
            .registerTypeAdapter(LegacyLimitData.class, new LegacyLimitDataSerializer())
            .registerTypeAdapter(LegacyCrateData.class, new LegacyCrateDataSerializer())
            .registerTypeAdapter(UserCrateData.class, new UserCrateDataSerializer());
    }

    @Override
    @NotNull
    protected Function<ResultSet, CrateUser> createUserFunction() {
        return resultSet -> {
            try {
                UUID uuid = UUID.fromString(resultSet.getString(COLUMN_USER_ID.getName()));
                String name = resultSet.getString(COLUMN_USER_NAME.getName());
                long dateCreated = resultSet.getLong(COLUMN_USER_DATE_CREATED.getName());
                long lastOnline = resultSet.getLong(COLUMN_USER_LAST_ONLINE.getName());

                Map<String, Integer> keys = this.gson.fromJson(resultSet.getString(COLUMN_KEYS.getName()), new TypeToken<Map<String, Integer>>() {}.getType());
                Map<String, Integer> keysOnHold = this.gson.fromJson(resultSet.getString(COLUMN_KEYS_ON_HOLD.getName()), new TypeToken<Map<String, Integer>>() {}.getType());
                Map<String, UserCrateData> crateDataMap = this.gson.fromJson(resultSet.getString(COLUMN_CRATE_DATA.getName()), new TypeToken<Map<String, UserCrateData>>(){}.getType());

                return new CrateUser(uuid, name, dateCreated, lastOnline, keys, keysOnHold, crateDataMap);
            }
            catch (SQLException exception) {
                exception.printStackTrace();
                return null;
            }
        };
    }

    @Override
    public void onSynchronize() {
        for (CrateUser user : this.plugin.getUserManager().getLoaded()) {
            if (user.isAutoSavePlanned()) continue;
            if (!user.isAutoSyncReady()) continue;

            // Database synchronization runs asynchronously; use the concurrent opening index instead of Bukkit Player lookups.
            if (this.plugin.getOpeningManager().getOpeningByPlayerIdMap().containsKey(user.getId())) continue;

            long revision = user.getRevision();
            CrateUser fresh = this.getUser(user.getId());
            if (fresh == null) continue;
            user.replaceSynchronizedDataIfUnchanged(fresh, revision);
        }

        this.plugin.getDataManager().handleSynchronization();
    }

    @Override
    protected void onInitialize() {
        super.onInitialize();

        this.createTable(this.tableCrateData, Lists.newList(
            COLUMN_CRATE_ID,
            COLUMN_LATEST_OPENER_ID,
            COLUMN_LATEST_OPENER_NAME,
            COLUMN_LATEST_REWARD_ID
        ));

        this.createTable(this.tableRewardLimits, Lists.newList(
            COLUMN_HOLDER,
            COLUMN_CRATE_ID,
            COLUMN_REWARD_ID,
            COLUMN_AMOUNT,
            COLUMN_RESET_DATE
        ));
    }

    @Override
    protected void addUpsertQueryData(@NotNull ValuedQuery<?, CrateUser> query) {
        query.setValue(COLUMN_CRATE_DATA, user -> this.gson.toJson(user.snapshotCrateDataMap()));
        query.setValue(COLUMN_KEYS, user -> this.gson.toJson(user.snapshotKeysMap()));
        query.setValue(COLUMN_KEYS_ON_HOLD, user -> this.gson.toJson(user.snapshotKeysOnHold()));
    }

    @Override
    protected void addSelectQueryData(@NotNull SelectQuery<CrateUser> query) {
        query.column(COLUMN_CRATE_DATA);
        query.column(COLUMN_KEYS);
        query.column(COLUMN_KEYS_ON_HOLD);
    }

    @Override
    protected void addTableColumns(@NotNull List<Column> columns) {
        columns.add(COLUMN_CRATE_DATA);
        columns.add(COLUMN_KEYS);
        columns.add(COLUMN_KEYS_ON_HOLD);
    }

    @NotNull
    public List<GlobalCrateData> loadCrateDatas() {
        SelectQuery<GlobalCrateData> query = new SelectQuery<>(DataQueries.CRATE_DATA_LOADER).all();

        return this.select(this.tableCrateData, query);
    }

    public void insertCrateData(@NotNull GlobalCrateData data) {
        this.updateCrateDatas(Collections.singleton(data));
    }

    @NotNull
    public CompletableFuture<Void> enqueueUpsertCrateDatas(@NotNull Set<GlobalCrateData> datas) {
        if (datas.isEmpty()) return CompletableFuture.completedFuture(null);
        return this.writeQueue.submit("upsert crate data", connection -> {
            for (GlobalCrateData data : datas) this.upsertCrateData(connection, data);
        });
    }

    public void updateCrateData(@NotNull GlobalCrateData data) {
        this.updateCrateDatas(Lists.newSet(data));
    }

    public void updateCrateDatas(@NotNull Set<GlobalCrateData> datas) {
        if (datas.isEmpty()) return;
        this.writeQueue.execute("upsert crate data", connection -> {
            for (GlobalCrateData data : datas) this.upsertCrateData(connection, data);
        });
    }

    public void deleteCrateData(@NotNull GlobalCrateData data) {
        this.delete(this.tableCrateData, DataQueries.CRATE_DATA_DELETE, data);
    }

    public void deleteCrateData(@NotNull Crate crate) {
        this.delete(this.tableCrateData, DataQueries.CRATE_DATA_DELETE_CRATE, crate);
    }



    @NotNull
    public List<RewardData> loadRewardLimits() {
        SelectQuery<RewardData> query = new SelectQuery<>(DataQueries.REWARD_LIMIT_LOADER).all();

        return this.select(this.tableRewardLimits, query);
    }

    public void insertRewardLimit(@NotNull RewardData limit) {
        this.updateRewardLimits(Collections.singleton(limit));
    }

    @NotNull
    public CompletableFuture<Void> enqueueUpsertRewardLimits(@NotNull Set<RewardData> limits) {
        if (limits.isEmpty()) return CompletableFuture.completedFuture(null);
        return this.writeQueue.submit("upsert reward limits", connection -> {
            for (RewardData limit : limits) this.upsertRewardLimit(connection, limit);
        });
    }

    public void updateRewardLimit(@NotNull RewardData limit) {
        this.updateRewardLimits(Lists.newSet(limit));
    }

    public void updateRewardLimits(@NotNull Set<RewardData> limits) {
        if (limits.isEmpty()) return;
        this.writeQueue.execute("upsert reward limits", connection -> {
            for (RewardData limit : limits) this.upsertRewardLimit(connection, limit);
        });
    }

    public void deleteRewardLimit(@NotNull RewardData limit) {
        this.delete(this.tableRewardLimits, DataQueries.REWARD_LIMIT_DELETE, limit);
    }

    public void deleteRewardLimits(@NotNull Crate crate) {
        this.delete(this.tableRewardLimits, DataQueries.REWARD_LIMIT_DELETE_CRATE, crate);
    }

    public void deleteRewardLimits(@NotNull Reward reward) {
        this.delete(this.tableRewardLimits, DataQueries.REWARD_LIMIT_DELETE_REWARD, reward);
    }

    public void deleteRewardLimits(@NotNull UUID playerId) {
        this.delete(this.tableRewardLimits, DataQueries.REWARD_LIMIT_DELETE_PLAYER, playerId);
    }
    private List<CrateUser> snapshotUsers(@NotNull Collection<CrateUser> users) {
        return users.stream().map(CrateUser::snapshotForPersistence).toList();
    }

    @Override
    public void saveUsersCommons(@NotNull Collection<CrateUser> users) {
        if (users.isEmpty()) return;
        List<CrateUser> snapshots = this.snapshotUsers(users);
        OrderedSqlWriteQueue.SqlWork work = connection -> {
            for (CrateUser user : snapshots) this.upsertUser(connection, user, false);
        };
        if (this.plugin.isStopping()) this.writeQueue.submit("upsert common user data", work);
        else this.writeQueue.execute("upsert common user data", work);
    }

    @Override
    public void saveUsersFully(@NotNull Collection<CrateUser> users) {
        if (users.isEmpty()) return;
        List<CrateUser> snapshots = this.snapshotUsers(users);
        OrderedSqlWriteQueue.SqlWork work = connection -> {
            for (CrateUser user : snapshots) this.upsertUser(connection, user, true);
        };
        if (this.plugin.isStopping()) this.writeQueue.submit("upsert full user data", work);
        else this.writeQueue.execute("upsert full user data", work);
    }

    @Override
    public void insertUser(@NotNull CrateUser user) {
        this.saveUsersFully(Collections.singletonList(user));
    }

    @NotNull
    public CompletableFuture<Void> enqueueUpsertUser(@NotNull CrateUser user) {
        CrateUser snapshot = user.snapshotForPersistence();
        return this.writeQueue.submit("upsert user " + snapshot.getId(), connection -> this.upsertUser(connection, snapshot, true));
    }

    @NotNull
    public CompletableFuture<Void> enqueueDeleteCrateData(@NotNull Crate crate) {
        return this.writeQueue.submitBatch("delete crate data " + crate.getId(), this.tableCrateData,
            DataQueries.CRATE_DATA_DELETE_CRATE, Collections.singletonList(crate));
    }

    @NotNull
    public CompletableFuture<Void> enqueueDeleteRewardLimits(@NotNull Crate crate) {
        return this.writeQueue.submitBatch("delete reward limits for crate " + crate.getId(), this.tableRewardLimits,
            DataQueries.REWARD_LIMIT_DELETE_CRATE, Collections.singletonList(crate));
    }

    @NotNull
    public CompletableFuture<Void> enqueueDeleteRewardLimits(@NotNull Crate crate, @NotNull Set<RewardKey> preserved) {
        if (preserved.isEmpty()) return this.enqueueDeleteRewardLimits(crate);
        return this.enqueueRewardLimitScopeDelete("delete reward limits for crate " + crate.getId(),
            new Column[]{COLUMN_CRATE_ID}, new String[]{crate.getId()}, preserved);
    }

    @NotNull
    public CompletableFuture<Void> enqueueDeleteRewardLimits(@NotNull Reward reward) {
        return this.writeQueue.submitBatch("delete reward limits for reward " + reward.getId(), this.tableRewardLimits,
            DataQueries.REWARD_LIMIT_DELETE_REWARD, Collections.singletonList(reward));
    }

    @NotNull
    public CompletableFuture<Void> enqueueDeleteRewardLimits(@NotNull Reward reward, @NotNull Set<RewardKey> preserved) {
        if (preserved.isEmpty()) return this.enqueueDeleteRewardLimits(reward);
        return this.enqueueRewardLimitScopeDelete("delete reward limits for reward " + reward.getId(),
            new Column[]{COLUMN_CRATE_ID, COLUMN_REWARD_ID},
            new String[]{reward.getCrate().getId(), reward.getId()}, preserved);
    }

    @NotNull
    public CompletableFuture<Void> enqueueDeleteRewardLimits(@NotNull UUID playerId) {
        return this.writeQueue.submitBatch("delete reward limits for player " + playerId, this.tableRewardLimits,
            DataQueries.REWARD_LIMIT_DELETE_PLAYER, Collections.singletonList(playerId));
    }

    @NotNull
    public CompletableFuture<Void> enqueueDeleteRewardLimits(@NotNull UUID playerId, @NotNull Set<RewardKey> preserved) {
        if (preserved.isEmpty()) return this.enqueueDeleteRewardLimits(playerId);
        return this.enqueueRewardLimitScopeDelete("delete reward limits for player " + playerId,
            new Column[]{COLUMN_HOLDER}, new String[]{playerId.toString()}, preserved);
    }

    private CompletableFuture<Void> enqueueRewardLimitScopeDelete(@NotNull String operation,
                                                                   @NotNull Column[] scopeColumns,
                                                                   @NotNull String[] scopeValues,
                                                                   @NotNull Set<RewardKey> preserved) {
        PreparedDelete delete = buildRewardLimitScopeDelete(this.tableRewardLimits, scopeColumns, scopeValues, preserved);
        return this.writeQueue.submit(operation, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(delete.sql())) {
                for (int index = 0; index < delete.parameters().size(); index++) {
                    statement.setString(index + 1, delete.parameters().get(index));
                }
                statement.executeUpdate();
            }
        });
    }

    static PreparedDelete buildRewardLimitScopeDelete(@NotNull String table, @NotNull Column[] scopeColumns,
                                                       @NotNull String[] scopeValues, @NotNull Set<RewardKey> preserved) {
        if (scopeColumns.length != scopeValues.length) throw new IllegalArgumentException("Scope column/value count mismatch");
        List<RewardKey> keys = List.copyOf(preserved);
        if (keys.isEmpty()) throw new IllegalArgumentException("At least one preserved reward key is required");

        StringBuilder sql = new StringBuilder("DELETE FROM ").append(SQLUtils.escape(table)).append(" WHERE ");
        List<String> parameters = new ArrayList<>();
        for (int index = 0; index < scopeColumns.length; index++) {
            if (index > 0) sql.append(" AND ");
            sql.append("LOWER(").append(scopeColumns[index].getNameEscaped()).append(") = LOWER(?)");
            parameters.add(scopeValues[index]);
        }
        sql.append(" AND NOT (");
        for (int index = 0; index < keys.size(); index++) {
            if (index > 0) sql.append(" OR ");
            sql.append("(LOWER(").append(COLUMN_HOLDER.getNameEscaped()).append(") = LOWER(?) AND LOWER(")
                .append(COLUMN_CRATE_ID.getNameEscaped()).append(") = LOWER(?) AND LOWER(")
                .append(COLUMN_REWARD_ID.getNameEscaped()).append(") = LOWER(?))");
            RewardKey key = keys.get(index);
            parameters.add(key.holder());
            parameters.add(key.crateId());
            parameters.add(key.rewardId());
        }
        sql.append(')');
        return new PreparedDelete(sql.toString(), List.copyOf(parameters));
    }

    record PreparedDelete(@NotNull String sql, @NotNull List<String> parameters) {}

    @NotNull
    public CompletableFuture<Void> enqueueDeleteRewardLimit(@NotNull RewardData limit) {
        return this.writeQueue.submitBatch("delete reward limit " + limit.getHolder() + "/" + limit.getCrateId() + "/" + limit.getRewardId(),
            this.tableRewardLimits, DataQueries.REWARD_LIMIT_DELETE, Collections.singletonList(limit));
    }

    private void upsertCrateData(@NotNull Connection connection, @NotNull GlobalCrateData data) throws SQLException {
        boolean exists = this.rowExists(connection, this.tableCrateData,
            new Column[]{COLUMN_CRATE_ID}, data.getCrateId());
        if (exists) this.executeOne(connection, this.tableCrateData, DataQueries.CRATE_DATA_UPDATE, data);
        else this.executeOne(connection, this.tableCrateData, DataQueries.CRATE_DATA_INSERT, data);
    }

    private void upsertRewardLimit(@NotNull Connection connection, @NotNull RewardData limit) throws SQLException {
        boolean exists = this.rowExists(connection, this.tableRewardLimits,
            new Column[]{COLUMN_HOLDER, COLUMN_CRATE_ID, COLUMN_REWARD_ID},
            limit.getHolder(), limit.getCrateId(), limit.getRewardId());
        if (exists) this.executeOne(connection, this.tableRewardLimits, DataQueries.REWARD_LIMIT_UPDATE, limit);
        else this.executeOne(connection, this.tableRewardLimits, DataQueries.REWARD_LIMIT_INSERT, limit);
    }

    private void upsertUser(@NotNull Connection connection, @NotNull CrateUser user, boolean fullData) throws SQLException {
        boolean exists = this.rowExists(connection, this.tableUsers, new Column[]{COLUMN_USER_ID}, user.getId().toString());
        if (exists) {
            UpdateQuery<CrateUser> query = UserQueries.updateCommons();
            if (fullData) this.addUpsertQueryData(query);
            this.executeOne(connection, this.tableUsers, query, user);
        }
        else {
            InsertQuery<CrateUser> query = UserQueries.insert();
            this.addUpsertQueryData(query);
            this.executeOne(connection, this.tableUsers, query, user);
        }
    }

    private boolean rowExists(@NotNull Connection connection, @NotNull String table, @NotNull Column[] columns,
                              @NotNull String... values) throws SQLException {
        if (columns.length != values.length) throw new IllegalArgumentException("Column/value count mismatch");
        StringBuilder conditions = new StringBuilder();
        for (int index = 0; index < columns.length; index++) {
            if (index > 0) conditions.append(" AND ");
            conditions.append("LOWER(").append(columns[index].getNameEscaped()).append(") = LOWER(?)");
        }
        String sql = "SELECT 1 FROM " + SQLUtils.escape(table) + " WHERE " + conditions + " LIMIT 1";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) statement.setString(index + 1, values[index]);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }

    private <T> void executeOne(@NotNull Connection connection, @NotNull String table,
                                @NotNull AbstractQuery<T> query, @NotNull T entity) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(query.createSQL(table))) {
            query.onExecute(statement, entity);
            statement.executeUpdate();
        }
    }
}
