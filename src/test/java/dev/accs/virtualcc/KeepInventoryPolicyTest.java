package dev.accs.virtualcc;

public final class KeepInventoryPolicyTest {
    private KeepInventoryPolicyTest() { }

    public static void run() {
        require(!KeepInventoryPolicy.keep(false, false, false, false), "explicitly disabled drops ordinary items");
        require(KeepInventoryPolicy.keep(false, true, false, false), "explicitly enabled keeps ordinary items");
        require(KeepInventoryPolicy.keep(true, null, false, false), "unset preference follows vanilla gamerule");
        require(!KeepInventoryPolicy.keep(false, null, false, false), "unset preference preserves vanilla drops");
        require(KeepInventoryPolicy.keep(false, false, true, false), "whitelist keeps item when preference is disabled");
        require(!KeepInventoryPolicy.keep(false, true, true, true), "blacklist takes precedence over keep and whitelist");
        require(!KeepInventoryPolicy.keep(true, null, true, true), "blacklist takes precedence over vanilla gamerule");
    }

    private static void require(boolean value, String check) {
        if (!value) throw new AssertionError(check);
    }
}
