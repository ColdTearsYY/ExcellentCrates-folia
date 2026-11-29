package su.nightexpress.excellentcrates.opening;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.opening.inventory.InventoryOpening;
import static org.mockito.Mockito.*;

class OpeningListenerTest {
    @Test
    void disconnectCloseAbandonsWithoutSkippingOrCompletingAnimation() {
        CratesPlugin plugin = mock(CratesPlugin.class);
        OpeningManager manager = mock(OpeningManager.class);
        doAnswer(call -> { call.getArgument(0, Runnable.class).run(); return null; }).when(manager).runOpeningAction(any());
        Player player = mock(Player.class);
        InventoryView view = mock(InventoryView.class);
        when(view.getPlayer()).thenReturn(player);
        InventoryOpening opening = mock(InventoryOpening.class);
        when(manager.getOpening(player)).thenReturn(opening);
        when(opening.isLaunched()).thenReturn(true);
        when(opening.canSkip()).thenReturn(true);
        new OpeningListener(plugin, manager).onInvOpeningClose(
            new InventoryCloseEvent(view, InventoryCloseEvent.Reason.DISCONNECT));
        verify(manager).abandonOpening(player);
        verify(opening, never()).instaRoll();
        verify(opening, never()).stop();
    }
}
