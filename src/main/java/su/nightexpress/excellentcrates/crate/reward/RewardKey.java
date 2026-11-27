package su.nightexpress.excellentcrates.crate.reward;

import org.jetbrains.annotations.NotNull;

import java.util.Locale;

public record RewardKey(@NotNull String holder, @NotNull String crateId, @NotNull String rewardId) {

    public RewardKey {
        holder = holder.toLowerCase(Locale.ROOT);
        crateId = crateId.toLowerCase(Locale.ROOT);
        rewardId = rewardId.toLowerCase(Locale.ROOT);
    }
}
