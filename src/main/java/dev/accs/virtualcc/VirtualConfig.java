package dev.accs.virtualcc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.registry.RegistryWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class VirtualConfig {
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static Path path() { return FabricLoader.getInstance().getConfigDir().resolve("ACCS/ACCSVirtualCC.json"); }
    boolean hudEnabled = true;
    int hudRefreshTicks = 20;
    int animationMillis = 1000;
    long[] withdrawalDenominations = {1, 16, 64};
    boolean underwaterWhenSubmerged = true;
    boolean underwaterWhenAirMissing = true;
    String atmTitle = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> | ATM</white>";
    String menuTitle = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> | ATM</white>";
    String depositTitle = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> | Deposit</white>";
    String withdrawTitle = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> | Withdraw</white>";
    String depositButtonLabel = "Deposit";
    String withdrawButtonLabel = "Withdraw";
    String balanceButtonLabel = "Current Balance: {balance}";
    String withdrawOneLabel = "Withdraw {amount} CC";
    String withdrawSixteenLabel = "Withdraw {amount} CC";
    String withdrawSixtyFourLabel = "Withdraw {amount} CC";
    String withdrawMaximumLabel = "Withdraw Maximum";
    String returnButtonLabel = "Return to ATM";
    String balanceMessage = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> | Balance: <yellow>{balance}</yellow> CC";
    String depositMessage = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> | Deposited <green>{amount}</green> CC.";
    String withdrawMessage = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> | Withdrew <yellow>{amount}</yellow> CC.";
    String errorMessage = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> |</white> <red>Transaction failed: {reason}</red>";
    String adminSuccessMessage = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> |</white> <green>{message}</green>";
    String keepInventoryEnabledMessage = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> |</white> <green>Keep inventory enabled.</green>";
    String keepInventoryDisabledMessage = "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> |</white> <yellow>Keep inventory disabled.</yellow>";
    List<String> keepInventoryWhitelist = new ArrayList<>();
    List<String> keepInventoryBlacklist = new ArrayList<>();
    String keepInventoryOnGlyph = "\uE00E", keepInventoryOffGlyph = "\uE00F";
    String keepInventoryForwardSpacing = "\uE104";
    // The 125px keep-inventory bitmap is balanced with +8px then -133px, preserving the currency's existing layout.
    String keepInventoryCenterSpacing = "\uE108\uE10D\uE10F";
    // Legacy single-template field retained for existing configuration files.
    String coinTemplate = "";
    List<String> coinTemplates = new ArrayList<>();
    String[] regularDigits = {"\uE003","\uE004","\uE005","\uE006","\uE007","\uE008","\uE009","\uE00A","\uE00B","\uE119"};
    String[] underwaterDigits = {"\uE00D","\uE110","\uE111","\uE112","\uE113","\uE114","\uE115","\uE116","\uE117","\uE118"};
    String regularComma = "\uE200", underwaterComma = "\uE209";
    String[] spacing = {"\uE201","\uE202","\uE203","\uE204","\uE205","\uE206","\uE207"};
    String normalIcon = "\uE002", underwaterIcon = "\uE208", iconSpacing = "\uE107";

    static VirtualConfig load() throws IOException {
        Path path = path();
        Files.createDirectories(path.getParent());
        if (!Files.exists(path)) {
            VirtualConfig defaults = new VirtualConfig();
            Files.writeString(path, GSON.toJson(defaults) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            return defaults;
        }
        VirtualConfig c;
        try { c = GSON.fromJson(Files.readString(path), VirtualConfig.class); }
        catch (RuntimeException e) { throw new IOException("Invalid ACCSVirtualCC config; it was preserved", e); }
        if (c == null || c.hudRefreshTicks < 1 || c.animationMillis < 0 || c.withdrawalDenominations == null || c.withdrawalDenominations.length != 3
            || Arrays.stream(c.withdrawalDenominations).anyMatch(v -> v <= 0) || c.regularDigits == null || c.regularDigits.length != 10
            || c.underwaterDigits == null || c.underwaterDigits.length != 10 || c.spacing == null || c.spacing.length != 7
            || Arrays.stream(c.regularDigits).anyMatch(VirtualConfig::blank) || Arrays.stream(c.underwaterDigits).anyMatch(VirtualConfig::blank)
            || Arrays.stream(c.spacing).anyMatch(VirtualConfig::blank) || blank(c.regularComma) || blank(c.underwaterComma)
            || blank(c.normalIcon) || blank(c.underwaterIcon) || blank(c.iconSpacing) || c.coinTemplate == null || c.coinTemplates == null
            || c.coinTemplates.stream().anyMatch(Objects::isNull)
            || c.keepInventoryWhitelist == null || c.keepInventoryBlacklist == null
            || c.keepInventoryWhitelist.stream().anyMatch(Objects::isNull) || c.keepInventoryBlacklist.stream().anyMatch(Objects::isNull)
            || blank(c.keepInventoryOnGlyph) || blank(c.keepInventoryOffGlyph) || blank(c.keepInventoryForwardSpacing) || blank(c.keepInventoryCenterSpacing)
            || blank(c.atmTitle) || blank(c.menuTitle) || blank(c.depositTitle) || blank(c.withdrawTitle)
            || blank(c.depositButtonLabel) || blank(c.withdrawButtonLabel) || blank(c.balanceButtonLabel)
            || blank(c.withdrawOneLabel) || blank(c.withdrawSixteenLabel) || blank(c.withdrawSixtyFourLabel)
            || blank(c.withdrawMaximumLabel) || blank(c.returnButtonLabel) || blank(c.balanceMessage)
            || blank(c.depositMessage) || blank(c.withdrawMessage) || blank(c.errorMessage) || blank(c.adminSuccessMessage)
            || blank(c.keepInventoryEnabledMessage) || blank(c.keepInventoryDisabledMessage))
            throw new IOException("Invalid ACCSVirtualCC config structure; it was preserved");
        return c;
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }

    ItemStack coin(RegistryWrapper.WrapperLookup registries) {
        List<String> encoded = new ArrayList<>(coinTemplates == null ? List.of() : coinTemplates);
        if (coinTemplate != null && !coinTemplate.isBlank()) encoded.add(0, coinTemplate);
        for (String value : encoded) {
            if (value == null || value.isBlank()) continue;
            try {
                var nbt = StringNbtReader.parse(value);
                ItemStack decoded = ItemStack.fromNbt(registries, nbt).orElse(ItemStack.EMPTY);
                if (!decoded.isEmpty()) return decoded;
            } catch (Exception ignored) { }
        }
        return ItemStack.EMPTY;
    }

    List<ItemStack> coins(RegistryWrapper.WrapperLookup registries) {
        List<ItemStack> decoded = new ArrayList<>();
        List<String> encoded = new ArrayList<>(coinTemplates == null ? List.of() : coinTemplates);
        if (coinTemplate != null && !coinTemplate.isBlank()) encoded.add(0, coinTemplate);
        for (String value : encoded) {
            if (value == null || value.isBlank()) continue;
            try {
                var nbt = StringNbtReader.parse(value);
                ItemStack stack = ItemStack.fromNbt(registries, nbt).orElse(ItemStack.EMPTY);
                if (!stack.isEmpty()) decoded.add(stack);
            } catch (Exception ignored) { }
        }
        return decoded;
    }

    String display(long amount, boolean underwater) {
        String digits = String.format(Locale.ROOT, "%,d", Math.min(Math.max(0L, amount), 9_999_999L));
        int count = digits.replace(",", "").length();
        String[] map = underwater ? underwaterDigits : regularDigits;
        StringBuilder out = new StringBuilder(spacing[Math.max(0, Math.min(6, count - 1))]);
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c == ',') out.append(underwater ? underwaterComma : regularComma);
            else if (c >= '0' && c <= '9') out.append(map[c - '0']);
        }
        return out.append(iconSpacing).append(underwater ? underwaterIcon : normalIcon).toString();
    }

    String display(long amount, boolean underwater, boolean keepInventory) {
        return keepInventoryForwardSpacing + (keepInventory ? keepInventoryOnGlyph : keepInventoryOffGlyph)
            + keepInventoryCenterSpacing + display(amount, underwater);
    }
}
