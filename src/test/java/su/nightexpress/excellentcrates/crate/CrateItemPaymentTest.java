package su.nightexpress.excellentcrates.crate;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CrateItemPaymentTest {

    @Test
    void locatesAndConsumesMovedStackFromCurrentInventory() {
        Inventory inventory = mock(Inventory.class);
        ItemStack crateStack = mock(ItemStack.class);
        ItemStack remainingStack = mock(ItemStack.class);
        when(inventory.getSize()).thenReturn(4);
        when(inventory.getItem(0)).thenReturn(null);
        when(inventory.getItem(1)).thenReturn(null);
        when(inventory.getItem(2)).thenReturn(crateStack);
        when(crateStack.getAmount()).thenReturn(2);
        when(crateStack.clone()).thenReturn(remainingStack);

        assertTrue(CrateItemPayment.hasMatchingItem(inventory, item -> item == crateStack));
        assertTrue(CrateItemPayment.takeOne(inventory, item -> item == crateStack));

        verify(remainingStack).setAmount(1);
        verify(inventory).setItem(2, remainingStack);
    }

    @Test
    void consumesLastMatchingItemAndDoesNotTouchInventoryWhenMissing() {
        Inventory inventory = mock(Inventory.class);
        ItemStack crateStack = mock(ItemStack.class);
        when(inventory.getSize()).thenReturn(2);
        when(inventory.getItem(0)).thenReturn(null);
        when(inventory.getItem(1)).thenReturn(crateStack);
        when(crateStack.getAmount()).thenReturn(1);

        assertTrue(CrateItemPayment.takeOne(inventory, item -> item == crateStack));
        verify(inventory).setItem(1, null);

        Inventory empty = mock(Inventory.class);
        when(empty.getSize()).thenReturn(1);
        when(empty.getItem(0)).thenReturn(null);
        assertFalse(CrateItemPayment.hasMatchingItem(empty, item -> item == crateStack));
        assertFalse(CrateItemPayment.takeOne(empty, item -> item == crateStack));
    }
}
