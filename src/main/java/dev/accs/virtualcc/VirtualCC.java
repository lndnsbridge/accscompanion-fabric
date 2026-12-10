package dev.accs.virtualcc;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import me.lucko.fabric.api.permissions.v0.Permissions;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.command.CommandSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import dev.accs.virtualcc.data.EconomyStore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static net.minecraft.server.command.CommandManager.*;

public final class VirtualCC implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("ACCSVirtualCC");
    private static VirtualCC INSTANCE;
    private final Map<UUID, Long> balanceCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Optional<Boolean>> keepInventoryOverrides = new HashMap<>();
    private final Map<UUID, Boolean> lastKeepInventoryState = new HashMap<>();
    private final List<Consumer<BalanceChange>> listeners = new CopyOnWriteArrayList<>();
    private VirtualConfig config;
    private EconomyStore store;
    private MinecraftServer server;
    private int ticks;

    static VirtualCC instance() { return INSTANCE; }
    @Override public void onInitialize() {
        if (FabricLoader.getInstance().getEnvironmentType() != EnvType.SERVER) return;
        INSTANCE = this;
        try { config = VirtualConfig.load(); }
        catch (IOException e) { throw new IllegalStateException("ACCSVirtualCC will not overwrite an invalid configuration", e); }
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));
        PayloadTypeRegistry.playS2C().register(CompanionPayloads.Balance.ID, CompanionPayloads.Balance.CODEC);
        PayloadTypeRegistry.playS2C().register(CompanionPayloads.KeepInventory.ID, CompanionPayloads.KeepInventory.CODEC);
        ServerLifecycleEvents.SERVER_STARTING.register(s -> {
            server = s;
            try {
                Path db = FabricLoader.getInstance().getConfigDir().resolve("ACCS/ACCSVirtualCC.sqlite");
                Files.createDirectories(db.getParent());
                store = new EconomyStore(db);
            } catch (IOException | SQLException e) { throw new IllegalStateException("Cannot open ACCSVirtualCC storage", e); }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            if (store != null) try { store.close(); } catch (SQLException e) { LOGGER.error("Failed to close economy database cleanly", e); }
            store = null; server = null;
        });
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            if (config.coins(s.getRegistryManager()).isEmpty()) LOGGER.warn("No Crazy Coin templates are saved. An operator must hold each valid item and run /virtualcc coin save before it can be deposited.");
            else if (config.coin(s.getRegistryManager()).isEmpty()) LOGGER.error("Saved Crazy Coin templates cannot be decoded with this server's registries; deposits and withdrawals are disabled until repaired.");
        });
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> handleUse(player, world, hit));
        AttackBlockCallback.EVENT.register((player, world, hand, pos, direction) -> handleAttack(player, world, pos));
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, entity) -> {
            try { requireStore().removeAtm(world.getRegistryKey().getValue().toString(),pos.getX(),pos.getY(),pos.getZ()); }
            catch (SQLException e) { LOGGER.error("Could not invalidate broken ATM at {}",pos,e); }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> {
            UUID id = handler.player.getUuid(); keepInventoryOverrides.remove(id); lastKeepInventoryState.remove(id);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> {
            UUID id = handler.player.getUuid();
            loadKeepInventoryOverride(id);
            s.execute(() -> {
                if (!handler.player.isDisconnected()) {
                    sendBalance(handler.player);
                    sendKeepInventory(handler.player, true);
                }
            });
        });
        LOGGER.info("ACCSVirtualCC loaded; configure a Crazy Coin template with /virtualcc coin save while holding the item.");
    }

    long balance(UUID player) {
        Long cached = balanceCache.get(player);
        if (cached != null) return cached;
        try { long value = requireStore().balance(player); balanceCache.put(player,value); return value; }
        catch (SQLException e) { LOGGER.error("Balance query failed for {}", player, e); throw new IllegalStateException("Balance storage failure", e); }
    }
    long[] withdrawalDenominations() { return config.withdrawalDenominations.clone(); }
    String guiLabel(String key) {
        return switch (key) {
            case "depositButtonLabel" -> config.depositButtonLabel;
            case "withdrawButtonLabel" -> config.withdrawButtonLabel;
            case "balanceButtonLabel" -> config.balanceButtonLabel;
            case "withdrawMaximumLabel" -> config.withdrawMaximumLabel;
            case "returnButtonLabel" -> config.returnButtonLabel;
            default -> "";
        };
    }
    String[] withdrawButtonLabels() { return new String[]{config.withdrawOneLabel,config.withdrawSixteenLabel,config.withdrawSixtyFourLabel}; }

    synchronized TransactionResult change(UUID player, long delta, String reason) {
        if (delta == Long.MIN_VALUE) return TransactionResult.failure(safeBalance(player), "overflow");
        try {
            long before = balance(player);
            var result = requireStore().change(player, delta, safeReason(reason));
            if (result.success()) changed(player, before, result.balance());
            return new TransactionResult(result.success(), result.balance(), result.reason());
        } catch (SQLException e) { LOGGER.error("Economy transaction failed for {} ({})", player, safeReason(reason), e); return TransactionResult.failure(safeBalance(player), "storage"); }
    }

    private long safeBalance(UUID player) { Long cached = balanceCache.get(player); if (cached != null) return cached; try { return requireStore().balance(player); } catch (Exception ignored) { return 0L; } }
    private EconomyStore requireStore() { if (store == null) throw new IllegalStateException("Economy store is not ready"); return store; }
    private static String safeReason(String reason) { if (reason == null || reason.isBlank()) return "api"; return reason.replaceAll("[^A-Za-z0-9_.:-]", "_").substring(0, Math.min(48, reason.length())); }
    public void onBalanceChange(Consumer<BalanceChange> listener) { listeners.add(Objects.requireNonNull(listener)); }

    private void changed(UUID player, long previousBalance, long newBalance) {
        if (server != null && !server.isOnThread()) { server.execute(() -> changed(player, previousBalance, newBalance)); return; }
        balanceCache.put(player, newBalance);
        BalanceChange event = new BalanceChange(player, newBalance);
        for (var listener : listeners) try { listener.accept(event); } catch (RuntimeException e) { LOGGER.error("Balance-change listener failed", e); }
        if (server != null) {
            ServerPlayerEntity online = server.getPlayerManager().getPlayer(player);
            if (online != null) sendBalance(online);
        }
    }

    private void tick(MinecraftServer server) {
        ticks++;
        if (ticks % 100 == 0) pruneChangedAtms(server);
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) sendKeepInventory(player, false);
    }

    private void sendBalance(ServerPlayerEntity player) {
        if (ServerPlayNetworking.canSend(player, CompanionPayloads.Balance.ID))
            ServerPlayNetworking.send(player, new CompanionPayloads.Balance(balance(player.getUuid())));
    }

    private void sendKeepInventory(ServerPlayerEntity player, boolean force) {
        boolean enabled = keepInventoryEnabled(player);
        Boolean previous = lastKeepInventoryState.get(player.getUuid());
        if ((force || previous == null || previous != enabled)
                && ServerPlayNetworking.canSend(player, CompanionPayloads.KeepInventory.ID)) {
            ServerPlayNetworking.send(player, new CompanionPayloads.KeepInventory(enabled));
            lastKeepInventoryState.put(player.getUuid(), enabled);
        }
    }

    private Optional<Boolean> keepInventoryOverride(UUID player) {
        Optional<Boolean> cached = keepInventoryOverrides.get(player);
        if (cached != null) return cached;
        if (store == null) return Optional.empty();
        try {
            Optional<Boolean> loaded = requireStore().keepInventoryOverride(player);
            keepInventoryOverrides.put(player, loaded);
            return loaded;
        } catch (SQLException e) {
            LOGGER.error("Could not read keep-inventory preference for {}", player, e);
            return Optional.empty();
        }
    }
    private void loadKeepInventoryOverride(UUID player) {
        if (store == null) return;
        try { keepInventoryOverrides.put(player, requireStore().keepInventoryOverride(player)); }
        catch (SQLException e) { LOGGER.error("Could not load keep-inventory preference for {}", player, e); }
    }
    private boolean keepInventoryEnabled(ServerPlayerEntity player) {
        return keepInventoryOverride(player.getUuid()).orElse(player.getWorld().getGameRules().getBoolean(GameRules.KEEP_INVENTORY));
    }
    private boolean hasDeathItemRules() {
        return !config.keepInventoryWhitelist.isEmpty() || !config.keepInventoryBlacklist.isEmpty();
    }
    public static boolean shouldApplyDeathRules(ServerPlayerEntity player) {
        VirtualCC self = INSTANCE;
        return self != null && (self.keepInventoryOverride(player.getUuid()).isPresent() || self.hasDeathItemRules());
    }
    public static Optional<Boolean> keepInventoryOverride(ServerPlayerEntity player) {
        VirtualCC self = INSTANCE;
        return self == null ? Optional.empty() : self.keepInventoryOverride(player.getUuid());
    }
    public static boolean keepInventoryEnabledFor(ServerPlayerEntity player) {
        VirtualCC self = INSTANCE;
        return self == null ? player.getWorld().getGameRules().getBoolean(GameRules.KEEP_INVENTORY) : self.keepInventoryEnabled(player);
    }
    public static boolean shouldKeepItemOnDeath(ServerPlayerEntity player, ItemStack stack) {
        if (stack.isEmpty()) return true;
        VirtualCC self = INSTANCE;
        if (self == null) return player.getWorld().getGameRules().getBoolean(GameRules.KEEP_INVENTORY);
        String itemId = Registries.ITEM.getId(stack.getItem()).toString();
        return KeepInventoryPolicy.keep(self.keepInventoryEnabled(player), null,
            self.config.keepInventoryWhitelist.contains(itemId), self.config.keepInventoryBlacklist.contains(itemId));
    }
    boolean isCoin(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        for (ItemStack template : config.coins(server.getRegistryManager()))
            if (matchesCoinStack(stack, template)) return true;
        return false;
    }
    static boolean matchesCoinStack(ItemStack stack, ItemStack template) {
        if (stack == null || stack.isEmpty() || template == null || template.isEmpty() || stack.getItem() != template.getItem()) return false;
        if (!hasValidCoinMarker(stack) || !hasValidCoinMarker(template)) return false;
        return ItemStack.areItemsAndComponentsEqual(withoutCoinMarker(stack), withoutCoinMarker(template));
    }
    private static boolean hasValidCoinMarker(ItemStack stack) {
        NbtComponent customData = stack.get(DataComponentTypes.CUSTOM_DATA);
        return customData == null || !customData.contains("ACCSItem") || "CrazyCoin".equals(customData.getNbt().getString("ACCSItem"));
    }
    private static ItemStack withoutCoinMarker(ItemStack original) {
        ItemStack normalized = original.copy();
        NbtComponent customData = normalized.get(DataComponentTypes.CUSTOM_DATA);
        if (customData != null) {
            NbtCompound data = customData.copyNbt();
            data.remove("ACCSItem");
            if (data.isEmpty()) normalized.remove(DataComponentTypes.CUSTOM_DATA);
            else normalized.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
        }
        return normalized;
    }
    ItemStack coinTemplate() { return config.coin(server.getRegistryManager()); }

    void finishDeposit(ServerPlayerEntity player, net.minecraft.inventory.SimpleInventory input) {
        if (!allowed(player, "accsvirtualcc.atm.deposit", true)) { returnInput(player, input); return; }
        long amount = 0;
        for (int i = 0; i < 26; i++) {
            ItemStack stack = input.getStack(i);
            if (stack.isEmpty()) continue;
            if (isCoin(stack)) amount += stack.getCount();
        }
        if (amount <= 0) { returnInput(player, input); return; }
        TransactionResult result = change(player.getUuid(), amount, "atm_deposit");
        if (!result.success()) {
            returnInput(player, input);
            VirtualMessages.send(player, config.errorMessage, "reason", result.reason());
            return;
        }
        for (int i = 0; i < 26; i++) {
            ItemStack stack = input.getStack(i);
            if (isCoin(stack)) input.setStack(i, ItemStack.EMPTY);
            else if (!stack.isEmpty()) { input.setStack(i,ItemStack.EMPTY); player.getInventory().offerOrDrop(stack); }
        }
        VirtualMessages.send(player, config.depositMessage, "amount", Long.toString(amount));
    }
    boolean depositStack(ServerPlayerEntity player, ItemStack stack) {
        if (stack.isEmpty() || !isCoin(stack)) return false;
        if (!allowed(player, "accsvirtualcc.atm.deposit", true)) return false;
        int amount = stack.getCount();
        TransactionResult result = change(player.getUuid(), amount, "atm_deposit");
        if (!result.success()) {
            VirtualMessages.send(player, config.errorMessage, "reason", result.reason());
            return false;
        }
        stack.decrement(amount);
        player.getInventory().markDirty();
        VirtualMessages.send(player, config.depositMessage, "amount", Integer.toString(amount));
        return true;
    }
    private void returnInput(ServerPlayerEntity player, net.minecraft.inventory.SimpleInventory input) {
        for (int i = 0; i < 26; i++) {
            ItemStack stack = input.getStack(i);
            if (!stack.isEmpty()) { input.setStack(i, ItemStack.EMPTY); player.getInventory().offerOrDrop(stack); }
        }
    }

    void withdraw(ServerPlayerEntity player, long amount) {
        if (!allowed(player, "accsvirtualcc.atm.withdraw", true)) return;
        if (amount <= 0) return;
        ItemStack template = coinTemplate();
        if (template.isEmpty()) { VirtualMessages.send(player, config.errorMessage, "reason", "coin item is not configured"); return; }
        long balance = balance(player.getUuid());
        if (amount > balance) { VirtualMessages.send(player, config.errorMessage, "reason", "insufficient balance"); return; }
        long capacity = capacity(player, template);
        if (amount > capacity) { VirtualMessages.send(player, config.errorMessage, "reason", "not enough inventory space"); return; }
        TransactionResult result = change(player.getUuid(), -amount, "atm_withdraw");
        if (!result.success()) { VirtualMessages.send(player, config.errorMessage, "reason", result.reason()); return; }
        long remaining = amount;
        int max = template.getMaxCount();
        while (remaining > 0) {
            int batch = (int) Math.min(remaining, max);
            player.getInventory().insertStack(template.copyWithCount(batch));
            remaining -= batch;
        }
        VirtualMessages.send(player, config.withdrawMessage, "amount", Long.toString(amount));
    }
    void withdrawMaximum(ServerPlayerEntity player) {
        ItemStack template = coinTemplate();
        if (template.isEmpty()) { VirtualMessages.send(player, config.errorMessage, "reason", "coin item is not configured"); return; }
        long amount = Math.min(balance(player.getUuid()), capacity(player, template));
        if (amount == 0) { VirtualMessages.send(player, config.errorMessage, "reason", "no withdrawable balance or space"); return; }
        withdraw(player, amount);
    }
    private long capacity(ServerPlayerEntity player, ItemStack template) {
        long count = 0;
        var inv = player.getInventory();
        for (int i = 0; i < PlayerInventory.MAIN_SIZE; i++) {
            ItemStack current = inv.getStack(i);
            if (current.isEmpty()) count += template.getMaxCount();
            else if (ItemStack.areItemsAndComponentsEqual(current, template)) count += Math.max(0, current.getMaxCount() - current.getCount());
        }
        return count;
    }

    static void open(ServerPlayerEntity player, VirtualScreenHandler.View view) {
        VirtualCC self = instance();
        if (!allowed(player, "accsvirtualcc.atm.use", true)) { VirtualMessages.send(player,self.config.errorMessage,"reason","permission denied"); return; }
        if (view == VirtualScreenHandler.View.DEPOSIT && !allowed(player, "accsvirtualcc.atm.deposit", true)) { VirtualMessages.send(player,self.config.errorMessage,"reason","permission denied"); return; }
        if (view == VirtualScreenHandler.View.WITHDRAW && !allowed(player, "accsvirtualcc.atm.withdraw", true)) { VirtualMessages.send(player,self.config.errorMessage,"reason","permission denied"); return; }
        String title = switch (view) { case MENU -> self.config.menuTitle; case DEPOSIT -> self.config.depositTitle; case WITHDRAW -> self.config.withdrawTitle; };
        Text text = VirtualMessages.text(player, title);
        player.openHandledScreen(new net.minecraft.screen.SimpleNamedScreenHandlerFactory((syncId, inventory, p) -> new VirtualScreenHandler(syncId, inventory, view), text));
    }

    private ActionResult handleUse(PlayerEntity raw, World world, BlockHitResult hit) {
        if (!(raw instanceof ServerPlayerEntity player) || !(world instanceof ServerWorld sw)) return ActionResult.PASS;
        BlockPos p = hit.getBlockPos();
        if (!isAtm(sw, p)) return ActionResult.PASS;
        if (!allowed(player, "accsvirtualcc.atm.use", true) || player.isSpectator() || !player.canModifyBlocks()
            || !player.canInteractWithBlockAt(p, 1.0) || !sw.canPlayerModifyAt(player, p)) return ActionResult.FAIL;
        open(player, VirtualScreenHandler.View.MENU); return ActionResult.SUCCESS;
    }
    private ActionResult handleAttack(PlayerEntity raw, World world, BlockPos p) {
        if (!(raw instanceof ServerPlayerEntity player) || !(world instanceof ServerWorld sw) || !isAtm(sw, p)) return ActionResult.PASS;
        if (!allowed(player, "accsvirtualcc.atm.use", true) || player.isSpectator() || !player.canModifyBlocks()
            || !player.canInteractWithBlockAt(p, 1.0) || !sw.canPlayerModifyAt(player, p)) return ActionResult.FAIL;
        open(player, VirtualScreenHandler.View.MENU); return ActionResult.SUCCESS;
    }
    private boolean isAtm(ServerWorld world, BlockPos p) {
        String id = Registries.BLOCK.getId(world.getBlockState(p).getBlock()).toString();
        try { return requireStore().isAtm(world.getRegistryKey().getValue().toString(), p.getX(), p.getY(), p.getZ(), id); }
        catch (SQLException e) { LOGGER.error("ATM lookup failed at {}", p, e); return false; }
    }
    private void pruneChangedAtms(MinecraftServer server) {
        try {
            for (var atm : requireStore().atms()) {
                var key = net.minecraft.registry.RegistryKey.of(net.minecraft.registry.RegistryKeys.WORLD, net.minecraft.util.Identifier.of(atm.dimension()));
                ServerWorld world = server.getWorld(key); if (world == null) continue;
                if (!world.isChunkLoaded(atm.x() >> 4, atm.z() >> 4)) continue;
                BlockPos pos = new BlockPos(atm.x(),atm.y(),atm.z());
                String current = Registries.BLOCK.getId(world.getBlockState(pos).getBlock()).toString();
                if (!current.equals(atm.blockId())) requireStore().removeAtm(atm.dimension(),atm.x(),atm.y(),atm.z());
            }
        } catch (SQLException | IllegalArgumentException e) { LOGGER.error("Could not verify ATM registrations",e); }
    }

    private void register(com.mojang.brigadier.CommandDispatcher<ServerCommandSource> d) {
        d.register(literal("keepinv").executes(c -> toggleKeepInventory(c.getSource())));
        var balance = literal("balance").executes(c -> showBalance(c.getSource(), c.getSource().getPlayer() == null ? null : c.getSource().getPlayer().getUuid(), true))
            .then(argument("player", StringArgumentType.word())
                .suggests((c,b) -> CommandSource.suggestMatching(server.getPlayerManager().getPlayerNames(), b))
                .executes(c -> showBalance(c.getSource(), resolve(c.getSource(), StringArgumentType.getString(c,"player")), false)));
        var atm = literal("atm")
            .then(literal("add").executes(c -> atm(c.getSource(), true)))
            .then(literal("remove").executes(c -> atm(c.getSource(), false)))
            .then(literal("list").executes(c -> atmList(c.getSource())));
        var admin = literal("admin")
            .then(literal("add").then(argument("player", StringArgumentType.word()).then(argument("amount", LongArgumentType.longArg(1))
                .executes(c -> admin(c.getSource(), "add", StringArgumentType.getString(c,"player"), LongArgumentType.getLong(c,"amount"))))))
            .then(literal("remove").then(argument("player", StringArgumentType.word()).then(argument("amount", LongArgumentType.longArg(1))
                .executes(c -> admin(c.getSource(), "remove", StringArgumentType.getString(c,"player"), LongArgumentType.getLong(c,"amount"))))))
            .then(literal("set").then(argument("player", StringArgumentType.word()).then(argument("amount", LongArgumentType.longArg(0))
                .executes(c -> admin(c.getSource(), "set", StringArgumentType.getString(c,"player"), LongArgumentType.getLong(c,"amount"))))));
        d.register(literal("virtualcc")
            .executes(c -> showBalance(c.getSource(), c.getSource().getPlayer() == null ? null : c.getSource().getPlayer().getUuid(), true))
            .then(balance)
            .then(literal("coin").then(literal("save").executes(c -> saveCoin(c.getSource()))))
            .then(atm)
            .then(admin)
            .then(literal("reload").executes(c -> reload(c.getSource()))));
    }
    private int toggleKeepInventory(ServerCommandSource src) {
        ServerPlayerEntity player = src.getPlayer();
        if (player == null) return error(src, "This command can only be used by a player.");
        if (!allowed(player, "accsvirtualcc.keepinv", true)) return error(src, "You do not have permission.");
        boolean enabled = !keepInventoryEnabled(player);
        try {
            requireStore().setKeepInventoryOverride(player.getUuid(), enabled);
            keepInventoryOverrides.put(player.getUuid(), Optional.of(enabled));
        } catch (SQLException e) {
            LOGGER.error("Could not save keep-inventory preference for {}", player.getUuid(), e);
            return error(src, "Could not save your keep-inventory preference.");
        }
        Text message = VirtualMessages.text(player, enabled ? config.keepInventoryEnabledMessage : config.keepInventoryDisabledMessage);
        player.sendMessage(message, false);
        sendKeepInventory(player, true);
        return 1;
    }
    private int showBalance(ServerCommandSource src, UUID target, boolean own) {
        if (!allowed(src, own ? "accsvirtualcc.balance" : "accsvirtualcc.admin", own ? 1 : 2)) return error(src, "You do not have permission.");
        if (target == null) return error(src, "Specify a player when running from console.");
        ServerPlayerEntity context = src.getPlayer();
        if (context == null) src.sendFeedback(() -> Text.literal("VirtualCC balance for " + target + ": " + balance(target) + " CC"), false);
        else src.sendFeedback(() -> VirtualMessages.text(context, config.balanceMessage, "balance", Long.toString(balance(target))), false);
        return 1;
    }
    private synchronized int admin(ServerCommandSource src, String action, String name, long amount) {
        if (!allowed(src, "accsvirtualcc.admin", 2)) return error(src,"You do not have permission.");
        UUID uuid = resolve(src,name); if (uuid == null) return error(src,"Unknown player. Offline names must be present in the local user cache.");
        TransactionResult result;
        if (action.equals("set")) {
            try { long before = balance(uuid); var r = requireStore().set(uuid, amount); result = new TransactionResult(r.success(),r.balance(),r.reason()); if (r.success()) changed(uuid,before,r.balance()); }
            catch (SQLException e) { LOGGER.error("Admin balance set failed",e); result = TransactionResult.failure(safeBalance(uuid),"storage"); }
        } else result = change(uuid, action.equals("add") ? amount : -amount, "admin_"+action);
        LOGGER.info("Admin economy transaction: actor={} target={} action={} amount={} success={} balance={}", src.getName(), uuid, action, amount, result.success(), result.balance());
        if (!result.success()) return error(src,"Transaction failed: " + result.reason());
        long finalBalance = result.balance();
        feedback(src,"" + action + " succeeded. New balance: " + finalBalance); return 1;
    }
    private UUID resolve(ServerCommandSource src, String name) {
        ServerPlayerEntity online = server.getPlayerManager().getPlayer(name); if (online != null) return online.getUuid();
        try { return UUID.fromString(name); } catch (IllegalArgumentException ignored) { }
        Path cache = server.getRunDirectory().resolve("usercache.json");
        if (!Files.isRegularFile(cache)) return null;
        try {
            for (var item : com.google.gson.JsonParser.parseString(Files.readString(cache)).getAsJsonArray()) {
                var entry = item.getAsJsonObject();
                if (entry.has("name") && entry.get("name").getAsString().equalsIgnoreCase(name))
                    return UUID.fromString(entry.get("uuid").getAsString());
            }
        } catch (Exception e) { LOGGER.warn("Could not read local usercache for offline player lookup"); }
        return null;
    }
    private int saveCoin(ServerCommandSource src) {
        if (!allowed(src,"accsvirtualcc.admin",2)) return error(src,"You do not have permission.");
        ServerPlayerEntity player = src.getPlayer(); if (player == null) return error(src,"Hold the Crazy Coin in game.");
        ItemStack held = player.getMainHandStack(); if (held.isEmpty()) return error(src,"Hold the Crazy Coin in your main hand.");
        NbtCompound markerData = new NbtCompound();
        NbtComponent priorData = held.get(DataComponentTypes.CUSTOM_DATA);
        if (priorData != null) markerData = priorData.copyNbt();
        markerData.putString("ACCSItem", "CrazyCoin");
        held.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(markerData));
        ItemStack candidate = held.copyWithCount(1);
        for (ItemStack saved : config.coins(server.getRegistryManager())) {
            if (matchesCoinStack(candidate, saved)) {
                feedback(src,"That Crazy Coin item is already saved.");
                return 1;
            }
        }
        if (config.coinTemplates == null) config.coinTemplates = new ArrayList<>();
        config.coinTemplates.add(candidate.encode(server.getRegistryManager()).toString());
        try { saveConfig(config); } catch (IOException e) { LOGGER.error("Could not save Crazy Coin template",e); return error(src,"Could not save item template; existing config was preserved."); }
        feedback(src,"Crazy Coin item saved. Total valid coin items: " + config.coins(server.getRegistryManager()).size() + "."); return 1;
    }
    private int atm(ServerCommandSource src, boolean add) {
        if (!allowed(src,"accsvirtualcc.atm.manage",2)) return error(src,"You do not have permission.");
        ServerPlayerEntity player = src.getPlayer(); if (player == null) return error(src,"This command requires a player targeting a block.");
        HitResult hit = player.raycast(player.getBlockInteractionRange(), 1.0F, false);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) return error(src,"Look at a block first.");
        BlockPos p = block.getBlockPos(); String dim = player.getWorld().getRegistryKey().getValue().toString();
        try {
            String blockId = Registries.BLOCK.getId(player.getWorld().getBlockState(p).getBlock()).toString();
            boolean changed = add ? requireStore().addAtm(dim,p.getX(),p.getY(),p.getZ(),blockId) : requireStore().removeAtm(dim,p.getX(),p.getY(),p.getZ());
            if (!changed) return error(src, add ? "That block is already registered." : "That block is not registered.");
            feedback(src,(add ? "Registered" : "Removed") + " ATM at " + dim + " " + p.toShortString()); return 1;
        } catch (SQLException e) { LOGGER.error("ATM registration failed",e); return error(src,"ATM storage failure."); }
    }
    private int atmList(ServerCommandSource src) {
        if (!allowed(src,"accsvirtualcc.atm.manage",2)) return error(src,"You do not have permission.");
        try { List<EconomyStore.Atm> entries = requireStore().atms(); feedback(src,entries.isEmpty() ? "No ATMs registered." : "Registered ATMs: " + entries.stream().map(a -> a.dimension()+" "+a.x()+" "+a.y()+" "+a.z()).collect(java.util.stream.Collectors.joining("; "))); return 1; }
        catch (SQLException e) { LOGGER.error("ATM listing failed",e); return error(src,"ATM storage failure."); }
    }
    private int reload(ServerCommandSource src) {
        if (!allowed(src,"accsvirtualcc.reload",2)) return error(src,"You do not have permission.");
        try { config = VirtualConfig.load(); feedback(src,"Configuration reloaded."); return 1; }
        catch (IOException e) { LOGGER.error("Config reload rejected; existing config retained",e); return error(src,"Config could not be loaded; old settings remain active."); }
    }
    private int error(ServerCommandSource src, String message) {
        src.sendError(VirtualMessages.text(server.getRegistryManager(), "<gold><b>ACCS</b></gold><white><b>VirtualCC</b></white><white> |</white> <red>"+message+"</red>")); return 0;
    }
    private void feedback(ServerCommandSource src, String message) {
        src.sendFeedback(() -> VirtualMessages.text(server.getRegistryManager(), config.adminSuccessMessage, "message", message), true);
    }
    private static boolean allowed(ServerCommandSource src, String node, int fallback) {
        if (src.getEntity() instanceof PlayerEntity player) return allowed(player, node, fallback != 2);
        return Permissions.check(src,"accsvirtualcc.*",fallback) || Permissions.check(src,node,fallback);
    }
    private static boolean allowed(PlayerEntity player, String node, boolean fallback) {
        return Permissions.check(player,"accsvirtualcc.*",false) || Permissions.check(player,node,fallback)
            || (!fallback && player.getCommandSource().hasPermissionLevel(2));
    }
    private static void saveConfig(VirtualConfig config) throws IOException {
        Path path = VirtualConfig.path();
        Path tmp = path.resolveSibling(path.getFileName()+".tmp");
        Files.writeString(tmp, VirtualConfig.GSON.toJson(config)+"\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        try { Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING); }
    }

    public record BalanceChange(UUID player, long balance) { }
    public record TransactionResult(boolean success, long balance, String reason) { static TransactionResult failure(long balance,String reason){return new TransactionResult(false,balance,reason);} }
}
