package dev.accs.virtualcc;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;

import java.io.IOException;

/** Client-only presentation for server-authoritative VirtualCC state. */
public final class CompanionClient implements ClientModInitializer {
    private static final long DISPLAY_CAP = 9_999_999L;
    private static volatile long balance;
    private static volatile boolean hasBalance;
    private static volatile boolean keepInventory;
    private static volatile boolean hasKeepInventory;
    private static volatile long animationFrom;
    private static volatile long animationTo;
    private static volatile long animationStarted;
    private static volatile long animationDurationNanos = 1_000_000_000L;
    private static VirtualConfig config;

    @Override
    public void onInitializeClient() {
        PayloadTypeRegistry.playS2C().register(CompanionPayloads.Balance.ID, CompanionPayloads.Balance.CODEC);
        PayloadTypeRegistry.playS2C().register(CompanionPayloads.KeepInventory.ID, CompanionPayloads.KeepInventory.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(CompanionPayloads.Balance.ID, (payload, context) ->
                context.client().execute(() -> acceptBalance(payload.value())));
        ClientPlayNetworking.registerGlobalReceiver(CompanionPayloads.KeepInventory.ID, (payload, context) ->
                context.client().execute(() -> {
                    keepInventory = payload.enabled();
                    hasKeepInventory = true;
                }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            hasBalance = false;
            hasKeepInventory = false;
            animationStarted = 0;
        });
        try {
            config = VirtualConfig.load();
            animationDurationNanos = Math.max(1L, config.animationMillis) * 1_000_000L;
        } catch (IOException exception) {
            config = new VirtualConfig();
        }
        HudRenderCallback.EVENT.register((drawContext, tickCounter) -> renderHud(drawContext));
    }

    private static void acceptBalance(long next) {
        long now = System.nanoTime();
        animationFrom = hasBalance ? currentBalance(now) : Math.min(next, DISPLAY_CAP);
        animationTo = Math.min(next, DISPLAY_CAP);
        animationStarted = now;
        balance = next;
        hasBalance = true;
    }

    private static long currentBalance(long now) {
        if (animationDurationNanos <= 1 || animationStarted == 0) return Math.min(balance, DISPLAY_CAP);
        double t = Math.min(1.0, Math.max(0.0, (double) (now - animationStarted) / animationDurationNanos));
        double eased = t * t * (3.0 - 2.0 * t);
        return Math.max(0L, Math.min(DISPLAY_CAP, Math.round(animationFrom + (animationTo - animationFrom) * eased)));
    }

    private static void renderHud(net.minecraft.client.gui.DrawContext drawContext) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        if (hasBalance && (config == null || config.hudEnabled)) {
            boolean underwater = client.player.isSubmergedIn(net.minecraft.registry.tag.FluidTags.WATER)
                    || client.player.getAir() < client.player.getMaxAir();
            String glyphs = (config == null ? new VirtualConfig() : config).display(currentBalance(System.nanoTime()), underwater);
            Text text = Text.literal(glyphs);
            int x = (drawContext.getScaledWindowWidth() - client.textRenderer.getWidth(text)) / 2;
            int y = drawContext.getScaledWindowHeight() - 50;
            drawContext.drawTextWithShadow(client.textRenderer, text, x, y, 0xFFFFFFFF);
        }
        if (hasKeepInventory) {
            int x = drawContext.getScaledWindowWidth() - 164;
            drawContext.fill(x, 6, x + 158, 32, 0xA0000000);
            drawContext.drawItem(new ItemStack(keepInventory ? Items.TOTEM_OF_UNDYING : Items.BARRIER), x + 4, 10);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal(keepInventory ? "Keep Inventory: On" : "Keep Inventory: Off"),
                    x + 26, 15, keepInventory ? 0x55FF55 : 0xFFFF55);
        }
    }
}
