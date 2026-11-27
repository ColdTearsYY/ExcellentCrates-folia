package su.nightexpress.excellentcrates.api.opening;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.crate.cost.Cost;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.crate.impl.CrateSource;

import java.util.Collection;
import java.util.List;
import java.util.function.BooleanSupplier;

public interface Opening {

    @Deprecated
    default void run() {
        this.start();
    }

    /** Install a payment gate which must succeed exactly once before any completion side effects. */
    default boolean deferPayment(@NotNull BooleanSupplier payment) {
        return false;
    }

    /** Discard an unpaid opening without accessing a retired player or delivering rewards. */
    default void abandon() {
    }

    void start();

    void stop();

    void tick();

    boolean isCompleted();

    long getInterval();

    long getTickCount();

    boolean isTickTime();

    boolean isRunning();

    @NotNull Player getPlayer();

    @NotNull CrateSource getSource();

    @NotNull Crate getCrate();

    @Nullable Cost getCost();

    @NotNull List<Reward> getRewards();
    default boolean isCompletionPaid() {
        return true;
    }

    void addReward(@NotNull Reward reward);

    void addRewards(@NotNull Collection<Reward> rewards);

    void instaRoll();

    boolean isRefundable();

    void setRefundable(boolean refundable);
}
