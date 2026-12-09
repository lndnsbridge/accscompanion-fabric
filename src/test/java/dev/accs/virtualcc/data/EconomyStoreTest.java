package dev.accs.virtualcc.data;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class EconomyStoreTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("accsvirtualcc-test-");
        Path file = dir.resolve("test.sqlite");
        UUID id = UUID.randomUUID();
        try {
            try (EconomyStore store = new EconomyStore(file)) {
                require(store.balance(id) == 0, "new balance");
                require(store.keepInventoryOverride(id).isEmpty(), "new player inherits vanilla keepInventory gamerule");
                store.setKeepInventoryOverride(id, true);
                require(store.keepInventoryOverride(id).orElse(false), "keepInventory preference saved");
                require(store.change(id,64,"test_deposit").success(), "credit 64");
                require(store.balance(id) == 64, "exact 1:1 credit");
                require(store.change(id,-65,"test_debit").reason().equals("insufficient"), "reject overdraft");
                require(store.balance(id) == 64, "failed debit does not mutate");
                require(store.addAtm("minecraft:overworld",1,64,2,"minecraft:stone"), "add ATM");
                require(!store.addAtm("minecraft:overworld",1,64,2,"minecraft:stone"), "duplicate ATM rejected");
                require(store.addAtm("minecraft:the_nether",1,64,2,"minecraft:stone"), "dimension-specific ATM");
                require(store.isAtm("minecraft:overworld",1,64,2,"minecraft:stone"), "ATM id match");
                require(!store.isAtm("minecraft:overworld",1,64,2,"minecraft:dirt"), "replacement invalidates ATM identity");
                require(store.set(id,Long.MAX_VALUE).success(), "set maximum balance");
                require(store.change(id,1,"test_overflow").reason().equals("overflow"), "reject signed overflow");
            }
            try (EconomyStore reopened = new EconomyStore(file)) {
                require(reopened.balance(id) == Long.MAX_VALUE, "balance survives reopen");
                require(reopened.keepInventoryOverride(id).orElse(false), "keepInventory preference survives reopen");
                reopened.setKeepInventoryOverride(id, false);
                require(!reopened.keepInventoryOverride(id).orElse(true), "explicit false preference persists");
                require(reopened.change(id,-Long.MAX_VALUE,"test_debit").success(), "debit maximum");
                require(reopened.balance(id) == 0, "nonnegative lower boundary");
            }
            try (EconomyStore concurrent = new EconomyStore(dir.resolve("concurrent.sqlite"))) {
                UUID concurrentId = UUID.randomUUID();
                ExecutorService pool = Executors.newFixedThreadPool(8);
                try {
                    List<Future<?>> futures = new ArrayList<>();
                    for (int t=0;t<8;t++) futures.add(pool.submit(() -> { for (int i=0;i<100;i++) try { if (!concurrent.change(concurrentId,1,"concurrent_test").success()) throw new AssertionError("credit failed"); } catch (Exception e) { throw new RuntimeException(e); } }));
                    for (Future<?> future : futures) future.get();
                } finally { pool.shutdownNow(); }
                require(concurrent.balance(concurrentId) == 800, "serialized concurrent credits");
            }
            System.out.println("EconomyStoreTest passed");
            dev.accs.virtualcc.VirtualConfigDisplayTest.run();
            System.out.println("VirtualConfigDisplayTest passed");
            dev.accs.virtualcc.KeepInventoryPolicyTest.run();
            System.out.println("KeepInventoryPolicyTest passed");
        } finally {
            try (var files = Files.list(dir)) { files.forEach(path -> { try { Files.deleteIfExists(path); } catch (Exception ignored) { } }); }
            Files.deleteIfExists(dir);
        }
    }
    private static void require(boolean condition,String check) { if (!condition) throw new AssertionError(check); }
}
