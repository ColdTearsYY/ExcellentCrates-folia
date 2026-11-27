package su.nightexpress.excellentcrates.data;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.crate.reward.RewardKey;
import su.nightexpress.excellentcrates.data.crate.GlobalCrateData;
import su.nightexpress.excellentcrates.data.reward.RewardData;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.*;

class DataManagerPersistenceTest {

    private record Fixture(DataManager manager, DataHandler handler) {}

    private static Fixture fixture() {
        CratesPlugin plugin = mock(CratesPlugin.class);
        DataHandler handler = mock(DataHandler.class);
        when(plugin.getDataHandler()).thenReturn(handler);
        return new Fixture(new DataManager(plugin), handler);
    }

    private static Crate crate(String id) {
        Crate crate = mock(Crate.class);
        when(crate.getId()).thenReturn(id);
        return crate;
    }

    @Test
    void failedCrateUpsertRemainsDirtyAndIsRetried() {
        Fixture fixture = fixture();
        Crate crate = crate("sample");
        CompletableFuture<Void> failed = new CompletableFuture<>();
        CompletableFuture<Void> retried = new CompletableFuture<>();
        when(fixture.handler().enqueueUpsertCrateDatas(anySet())).thenReturn(failed, retried);

        GlobalCrateData data = fixture.manager().getCrateDataOrCreate(crate);
        failed.completeExceptionally(new IllegalStateException("simulated SQL failure"));

        assertTrue(data.isDirty(), "failed persistence must not acknowledge the snapshot");
        fixture.manager().saveCrateDatas();
        verify(fixture.handler(), times(2)).enqueueUpsertCrateDatas(anySet());

        retried.complete(null);
        assertFalse(data.isDirty(), "only a successful unchanged snapshot may clear dirty state");
    }

    @Test
    void staleCrateReadCannotResurrectConcurrentDeletion() {
        Fixture fixture = fixture();
        Crate crate = crate("sample");
        when(fixture.handler().enqueueDeleteCrateData(crate)).thenReturn(new CompletableFuture<>());
        when(fixture.handler().loadCrateDatas()).thenAnswer(invocation -> {
            fixture.manager().deleteCrateData(crate);
            return List.of(new GlobalCrateData("sample", null, null, "stale-reward"));
        });

        fixture.manager().loadCrateDatas();

        assertNull(fixture.manager().getCrateData("sample"));
    }

    @Test
    void crateDeleteFailureKeepsTombstoneAndRetries() {
        Fixture fixture = fixture();
        Crate crate = crate("sample");
        CompletableFuture<Void> failed = new CompletableFuture<>();
        CompletableFuture<Void> retried = new CompletableFuture<>();
        when(fixture.handler().enqueueDeleteCrateData(crate)).thenReturn(failed, retried);
        when(fixture.handler().loadCrateDatas()).thenReturn(List.of(new GlobalCrateData("sample", null, null, null)));

        fixture.manager().deleteCrateData(crate);
        failed.completeExceptionally(new IllegalStateException("simulated SQL failure"));
        fixture.manager().loadCrateDatas();

        assertNull(fixture.manager().getCrateData("sample"), "pending delete must suppress stale database rows");
        fixture.manager().saveCrateDatas();
        verify(fixture.handler(), times(2)).enqueueDeleteCrateData(crate);

        retried.complete(null);
        assertNull(fixture.manager().getCrateData("sample"));
    }

    @Test
    void recreateEnqueuesUpsertAfterDelete() {
        Fixture fixture = fixture();
        Crate crate = crate("sample");
        when(fixture.handler().enqueueDeleteCrateData(crate)).thenReturn(new CompletableFuture<>());
        when(fixture.handler().enqueueUpsertCrateDatas(anySet())).thenReturn(new CompletableFuture<>());

        fixture.manager().deleteCrateData(crate);
        GlobalCrateData recreated = fixture.manager().getCrateDataOrCreate(crate);

        var order = inOrder(fixture.handler());
        order.verify(fixture.handler()).enqueueDeleteCrateData(crate);
        order.verify(fixture.handler()).enqueueUpsertCrateDatas(anySet());
        assertSame(recreated, fixture.manager().getCrateData("SAMPLE"));
        assertTrue(recreated.isDirty());
    }

    @Test
    void failedRewardDeleteStaysVisibleAsTombstoneUntilRetry() {
        Fixture fixture = fixture();
        Crate crate = crate("sample");
        Reward reward = mock(Reward.class);
        when(reward.getCrate()).thenReturn(crate);
        when(reward.getId()).thenReturn("reward");
        CompletableFuture<Void> failed = new CompletableFuture<>();
        CompletableFuture<Void> retried = new CompletableFuture<>();
        when(fixture.handler().enqueueDeleteRewardLimits(eq(crate), anySet())).thenReturn(failed, retried);
        when(fixture.handler().loadRewardLimits()).thenReturn(List.of(new RewardData("sample", "reward", "sample", 9, 0L)));

        fixture.manager().deleteRewardLimits(crate);
        failed.completeExceptionally(new IllegalStateException("simulated SQL failure"));
        fixture.manager().loadRewardLimits();

        assertNull(fixture.manager().getRewardLimit(reward, (Player) null));
        fixture.manager().saveRewardLimits();
        verify(fixture.handler(), times(2)).enqueueDeleteRewardLimits(eq(crate), anySet());
        retried.complete(null);
        assertNull(fixture.manager().getRewardLimit(reward, (Player) null));
    }

    @Test
    void recreatedRewardSurvivesRetryOfBroadRewardDelete() {
        Fixture fixture = fixture();
        Crate crate = crate("sample");
        Reward reward = mock(Reward.class);
        when(reward.getCrate()).thenReturn(crate);
        when(reward.getId()).thenReturn("reward");
        CompletableFuture<Void> failed = new CompletableFuture<>();
        CompletableFuture<Void> retried = new CompletableFuture<>();
        when(fixture.handler().enqueueDeleteRewardLimits(eq(crate), anySet())).thenReturn(failed, retried);
        when(fixture.handler().enqueueUpsertRewardLimits(anySet())).thenReturn(CompletableFuture.completedFuture(null));

        fixture.manager().deleteRewardLimits(crate);
        failed.completeExceptionally(new IllegalStateException("simulated SQL failure"));
        RewardData recreated = fixture.manager().getRewardLimitOrCreate(reward, null);
        fixture.manager().saveRewardLimits();

        RewardKey key = new RewardKey("sample", "sample", "reward");
        assertSame(recreated, fixture.manager().getRewardLimit(reward, null));
        verify(fixture.handler(), times(2)).enqueueDeleteRewardLimits(eq(crate), anySet());
        verify(fixture.handler()).enqueueDeleteRewardLimits(eq(crate), argThat(preserved -> preserved.contains(key)));
        retried.complete(null);
    }

    @Test
    void scopedRewardDeletePreservesExactKeysAndOtherScopesInSqlite() throws Exception {
        RewardKey preserved = new RewardKey("user-a", "box", "r1");
        DataHandler.PreparedDelete delete = DataHandler.buildRewardLimitScopeDelete("reward_limits",
            new su.nightexpress.nightcore.db.sql.column.Column[]{DataHandler.COLUMN_CRATE_ID},
            new String[]{"box"}, java.util.Set.of(preserved));

        try (java.sql.Connection connection = java.sql.DriverManager.getConnection("jdbc:sqlite::memory:");
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE reward_limits (holder TEXT, crateId TEXT, rewardId TEXT, amount TEXT, resetDate TEXT)");
            statement.execute("INSERT INTO reward_limits VALUES ('USER-A', 'BOX', 'R1', '1', '0'), ('USER-B', 'box', 'r2', '2', '0'), ('user-c', 'other', 'r3', '3', '0')");
            try (java.sql.PreparedStatement prepared = connection.prepareStatement(delete.sql())) {
                for (int index = 0; index < delete.parameters().size(); index++) {
                    prepared.setString(index + 1, delete.parameters().get(index));
                }
                prepared.executeUpdate();
            }

            java.util.Set<String> remaining = new java.util.HashSet<>();
            try (java.sql.ResultSet results = statement.executeQuery("SELECT holder, crateId, rewardId FROM reward_limits")) {
                while (results.next()) remaining.add(results.getString(1) + "/" + results.getString(2) + "/" + results.getString(3));
            }
            assertEquals(java.util.Set.of("USER-A/BOX/R1", "user-c/other/r3"), remaining);
        }
    }
}
