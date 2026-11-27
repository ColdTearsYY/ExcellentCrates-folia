package su.nightexpress.excellentcrates.data;

import org.junit.jupiter.api.Test;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DataManagerShutdownTest {
    @Test
    void failedDeletionRetriesDuringShutdownBeforeStateIsDiscarded() {
        CratesPlugin plugin = mock(CratesPlugin.class);
        DataHandler handler = mock(DataHandler.class);
        when(plugin.getDataHandler()).thenReturn(handler);
        Crate crate = mock(Crate.class);
        when(crate.getId()).thenReturn("sample");
        when(handler.enqueueDeleteCrateData(crate)).thenReturn(
            CompletableFuture.failedFuture(new IllegalStateException("initial delete failed")),
            CompletableFuture.failedFuture(new IllegalStateException("shutdown retry failed")),
            CompletableFuture.completedFuture(null));
        DataManager manager = new DataManager(plugin);
        manager.deleteCrateData(crate);
        manager.onShutdown();
        verify(handler, times(3)).enqueueDeleteCrateData(crate);
        verify(plugin, never()).error(anyString());
        assertTrue(manager.getCrateDatas().isEmpty());
    }

    @Test
    void persistentDeletionFailureIsBoundedAndReported() {
        CratesPlugin plugin = mock(CratesPlugin.class);
        DataHandler handler = mock(DataHandler.class);
        when(plugin.getDataHandler()).thenReturn(handler);
        Crate crate = mock(Crate.class);
        when(crate.getId()).thenReturn("sample");
        when(handler.enqueueDeleteCrateData(crate)).thenAnswer(invocation ->
            CompletableFuture.failedFuture(new IllegalStateException("database unavailable")));
        DataManager manager = new DataManager(plugin);
        manager.deleteCrateData(crate);
        manager.onShutdown();
        verify(handler, times(4)).enqueueDeleteCrateData(crate);
        verify(plugin).error(contains("did not persist every dirty record"));
    }
}
