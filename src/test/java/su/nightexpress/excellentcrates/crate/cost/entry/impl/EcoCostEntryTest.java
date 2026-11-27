package su.nightexpress.excellentcrates.crate.cost.entry.impl;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import su.nightexpress.nightcore.bridge.currency.Currency;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EcoCostEntryTest {

    @Test
    void partialDebitIsCompensatedWhenProviderThrows() {
        Player player = mock(Player.class);
        Currency currency = mock(Currency.class);
        AtomicReference<Double> balance = new AtomicReference<>(10D);
        when(currency.queryBalance(player)).thenAnswer(invocation -> balance.get());
        doAnswer(invocation -> {
            balance.updateAndGet(value -> value - 2D);
            throw new IllegalStateException("provider failed after partial debit");
        }).when(currency).withdraw(player, 5D);
        doAnswer(invocation -> {
            balance.updateAndGet(value -> value + invocation.getArgument(1, Double.class));
            return null;
        }).when(currency).deposit(eq(player), anyDouble());

        assertThrows(IllegalStateException.class, () -> EcoCostEntry.takeConfirmed(currency, player, 5D));

        assertEquals(10D, balance.get());
        verify(currency).deposit(player, 2D);
    }
}
