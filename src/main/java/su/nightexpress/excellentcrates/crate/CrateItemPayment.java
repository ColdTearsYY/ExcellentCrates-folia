package su.nightexpress.excellentcrates.crate;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.function.Predicate;

/** Player-owner-only inventory operation for consuming one matching physical crate item. */
final class CrateItemPayment {

    private CrateItemPayment() {
    }

    static boolean hasMatchingItem(Inventory inventory, Predicate<ItemStack> matcher) {
        return findSlot(inventory, matcher) >= 0;
    }

    static boolean takeOne(Inventory inventory, Predicate<ItemStack> matcher) {
        int slot = findSlot(inventory, matcher);
        if (slot < 0) return false;

        ItemStack current = inventory.getItem(slot);
        if (current == null || current.getAmount() <= 0 || !matcher.test(current)) return false;
        if (current.getAmount() == 1) {
            inventory.setItem(slot, null);
        }
        else {
            ItemStack remaining = current.clone();
            remaining.setAmount(current.getAmount() - 1);
            inventory.setItem(slot, remaining);
        }
        return true;
    }

    private static int findSlot(Inventory inventory, Predicate<ItemStack> matcher) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && item.getAmount() > 0 && matcher.test(item)) {
                return slot;
            }
        }
        return -1;
    }
}
