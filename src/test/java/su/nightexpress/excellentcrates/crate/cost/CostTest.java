package su.nightexpress.excellentcrates.crate.cost;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import su.nightexpress.excellentcrates.api.cost.CostEntry;
import su.nightexpress.nightcore.bridge.item.AdaptedItem;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CostTest {

    @Test
    void rollsBackEarlierEntriesWhenLaterDebitFails() {
        Player player = mock(Player.class);
        CostEntry first = mock(CostEntry.class);
        CostEntry second = mock(CostEntry.class);
        for (CostEntry entry : List.of(first, second)) {
            when(entry.isValid()).thenReturn(true);
            when(entry.hasEnough(player)).thenReturn(true);
        }
        doThrow(new IllegalStateException("debit rejected")).when(second).take(player);
        Cost cost = new Cost("test", true, "Test", mock(AdaptedItem.class), List.of(first, second));

        assertThrows(IllegalStateException.class, () -> cost.takeAll(player));
        verify(first).take(player);
        verify(first).refund(player);
        verify(second, never()).refund(player);
    }

    @Test
    void maximumOpeningsAreBoundedByEveryCostEntry() {
        Player player = mock(Player.class);
        CostEntry first = mock(CostEntry.class);
        CostEntry second = mock(CostEntry.class);
        when(first.countPossibleOpenings(player)).thenReturn(8);
        when(second.countPossibleOpenings(player)).thenReturn(3);
        Cost cost = new Cost("test", true, "Test", mock(AdaptedItem.class), List.of(first, second));

        assertEquals(3, cost.countMaxOpenings(player));
    }

    @Test
    void refundAttemptsEveryEntryWhenOneProviderThrows() {
        Player player = mock(Player.class);
        CostEntry first = mock(CostEntry.class);
        CostEntry broken = mock(CostEntry.class);
        CostEntry last = mock(CostEntry.class);
        IllegalStateException failure = new IllegalStateException("refund failed");
        doThrow(failure).when(broken).refund(player);
        Cost cost = new Cost("test", true, "Test", mock(AdaptedItem.class), List.of(first, broken, last));

        assertSame(failure, assertThrows(IllegalStateException.class, () -> cost.refundAll(player)));
        verify(last).refund(player);
        verify(broken).refund(player);
        verify(first).refund(player);
    }
}
