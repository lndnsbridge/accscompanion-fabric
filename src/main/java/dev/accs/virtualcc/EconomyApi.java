package dev.accs.virtualcc;

import java.util.UUID;
import java.util.function.Consumer;

/** Stable entry point for other ACCS mods; all mutations are persisted atomically. */
public final class EconomyApi {
    private EconomyApi() { }
    public static long balance(UUID player) { return VirtualCC.instance().balance(player); }
    public static boolean canAfford(UUID player, long amount) { return amount >= 0 && balance(player) >= amount; }
    public static VirtualCC.TransactionResult credit(UUID player, long amount, String reason) {
        if (amount < 0) return VirtualCC.TransactionResult.failure(balance(player), "negative");
        return VirtualCC.instance().change(player, amount, reason);
    }
    public static VirtualCC.TransactionResult debit(UUID player, long amount, String reason) {
        if (amount < 0) return VirtualCC.TransactionResult.failure(balance(player), "negative");
        return VirtualCC.instance().change(player, -amount, reason);
    }
    public static VirtualCC.TransactionResult debitIfAffordable(UUID player, long amount, String reason) { return debit(player, amount, reason); }
    public static void onBalanceChange(Consumer<VirtualCC.BalanceChange> listener) { VirtualCC.instance().onBalanceChange(listener); }
}
