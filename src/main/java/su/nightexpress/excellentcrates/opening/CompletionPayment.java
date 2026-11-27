package su.nightexpress.excellentcrates.opening;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** A one-shot payment gate. Unfinished/abandoned animations have no debit to refund. */
public final class CompletionPayment {
    private enum State { PENDING, PAID, REJECTED, CANCELLED }

    private final BooleanSupplier charge;
    private State state = State.PENDING;

    public CompletionPayment(BooleanSupplier charge) {
        this.charge = Objects.requireNonNull(charge);
    }

    public synchronized boolean pay() {
        if (this.state != State.PENDING) return false;
        // Mark before calling external code: an exception must never cause an automatic second debit.
        this.state = State.REJECTED;
        if (!this.charge.getAsBoolean()) return false;
        this.state = State.PAID;
        return true;
    }

    public synchronized void cancel() {
        if (this.state == State.PENDING) this.state = State.CANCELLED;
    }

    public synchronized boolean isPaid() {
        return this.state == State.PAID;
    }
}
