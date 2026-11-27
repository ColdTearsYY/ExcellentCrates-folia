package su.nightexpress.excellentcrates.opening;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CompletionPaymentTest {

    @Test
    void paymentRunsAtMostOnceAcrossConcurrentCompletionAttempts() throws Exception {
        AtomicInteger charges = new AtomicInteger();
        CompletionPayment payment = new CompletionPayment(() -> {
            charges.incrementAndGet();
            return true;
        });
        int attempts = 16;
        CountDownLatch ready = new CountDownLatch(attempts);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(attempts)) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int index = 0; index < attempts; index++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return payment.pay();
                }));
            }
            ready.await();
            start.countDown();
            long accepted = 0;
            for (Future<Boolean> result : results) if (result.get()) accepted++;
            assertEquals(1, accepted);
        }
        assertEquals(1, charges.get());
        assertTrue(payment.isPaid());
    }

    @Test
    void rejectedOrCancelledPaymentCannotBeRetried() {
        AtomicInteger charges = new AtomicInteger();
        CompletionPayment rejected = new CompletionPayment(() -> {
            charges.incrementAndGet();
            return false;
        });
        assertFalse(rejected.pay());
        assertFalse(rejected.pay());

        CompletionPayment cancelled = new CompletionPayment(() -> {
            charges.incrementAndGet();
            return true;
        });
        cancelled.cancel();
        assertFalse(cancelled.pay());
        assertFalse(cancelled.isPaid());
        assertEquals(1, charges.get());
    }
}
