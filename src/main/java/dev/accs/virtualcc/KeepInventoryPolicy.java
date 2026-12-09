package dev.accs.virtualcc;

/** Pure precedence rule shared by death handling and regression tests. */
final class KeepInventoryPolicy {
    private KeepInventoryPolicy() { }

    static boolean keep(boolean vanillaDefault, Boolean playerOverride, boolean whitelisted, boolean blacklisted) {
        if (blacklisted) return false;
        return Boolean.TRUE.equals(playerOverride) || (playerOverride == null && vanillaDefault) || whitelisted;
    }
}
