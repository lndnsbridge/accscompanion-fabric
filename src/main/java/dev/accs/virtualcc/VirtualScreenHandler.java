package dev.accs.virtualcc;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.slot.Slot;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/** Server-owned inventory GUI. Controls are locked slots handled only on the server. */
final class VirtualScreenHandler extends ScreenHandler {
    enum View { MENU, DEPOSIT, WITHDRAW }
    private final View view;
    private final SimpleInventory contents;
    private final PlayerInventory playerInventory;
    private boolean closed;

    VirtualScreenHandler(int syncId, PlayerInventory playerInventory, View view) {
        super(ScreenHandlerType.GENERIC_9X3, syncId);
        this.view = view; this.playerInventory = playerInventory;
        this.contents = new SimpleInventory(27);
        for (int i = 0; i < 27; i++) {
            final int index = i;
            boolean control = true;
            addSlot(new Slot(contents, i, 8 + (i % 9) * 18, 18 + (i / 9) * 18) {
                @Override public boolean canInsert(ItemStack stack) {
                    return !control && view == View.DEPOSIT && VirtualCC.instance().isCoin(stack);
                }
                @Override public boolean canTakeItems(PlayerEntity player) { return !control; }
            });
        }
        for (int row = 0; row < 3; row++) for (int col = 0; col < 9; col++)
            addSlot(new Slot(playerInventory, col + row * 9 + 9, 8 + col * 18, 84 + row * 18));
        for (int col = 0; col < 9; col++) addSlot(new Slot(playerInventory, col, 8 + col * 18, 142));
        if (view == View.MENU) {
            button(11, Items.GOLD_INGOT, VirtualCC.instance().guiLabel("depositButtonLabel")); button(13, Items.EMERALD, VirtualCC.instance().guiLabel("withdrawButtonLabel"));
            button(15, Items.PAPER, VirtualCC.instance().guiLabel("balanceButtonLabel").replace("{balance}",Long.toString(VirtualCC.instance().balance(playerInventory.player.getUuid()))));
        } else if (view == View.WITHDRAW) {
            long[] denominations = VirtualCC.instance().withdrawalDenominations();
            String[] labels = VirtualCC.instance().withdrawButtonLabels();
            button(10, Items.COPPER_INGOT, labels[0].replace("{amount}",Long.toString(denominations[0])));
            button(12, Items.IRON_INGOT, labels[1].replace("{amount}",Long.toString(denominations[1])));
            button(14, Items.GOLD_INGOT, labels[2].replace("{amount}",Long.toString(denominations[2])));
            button(16, Items.DIAMOND, VirtualCC.instance().guiLabel("withdrawMaximumLabel"));
            button(26, Items.ARROW, VirtualCC.instance().guiLabel("returnButtonLabel"));
        } else {
            button(13, Items.PAPER, "Click a Crazy Coin stack in your inventory to deposit it");
            button(26, Items.ARROW, VirtualCC.instance().guiLabel("returnButtonLabel"));
        }
    }

    private void button(int slot, net.minecraft.item.Item item, String name) {
        ItemStack stack = new ItemStack(item);
        stack.set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME, Text.literal(name));
        contents.setStack(slot, stack);
    }

    @Override public boolean canUse(PlayerEntity player) { return !player.isRemoved(); }
    @Override public ItemStack quickMove(PlayerEntity player, int slotIndex) {
        if (view == View.DEPOSIT) {
            if (player instanceof ServerPlayerEntity serverPlayer && slotIndex >= 27 && slotIndex < slots.size()) {
                Slot clicked = slots.get(slotIndex);
                if (clicked.hasStack()) VirtualCC.instance().depositStack(serverPlayer, clicked.getStack());
                sendContentUpdates();
            }
            return ItemStack.EMPTY;
        }
        if (slotIndex < 0 || slotIndex >= slots.size()) return ItemStack.EMPTY;
        if (slotIndex < 27 && isControl(slotIndex)) return ItemStack.EMPTY;
        Slot slot = slots.get(slotIndex);
        if (!slot.hasStack()) return ItemStack.EMPTY;
        ItemStack stack = slot.getStack(); ItemStack original = stack.copy();
        if (slotIndex >= 27) {
            if (view != View.DEPOSIT || !VirtualCC.instance().isCoin(stack) || !insertItem(stack, 0, 26, false)) return ItemStack.EMPTY;
        } else if (!insertItem(stack, 27, slots.size(), true)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setStack(ItemStack.EMPTY); else slot.markDirty();
        return original;
    }

    @Override public void onSlotClick(int slotIndex, int button, net.minecraft.screen.slot.SlotActionType action, PlayerEntity player) {
        if (view == View.DEPOSIT) {
            if (player instanceof ServerPlayerEntity serverPlayer) {
                if (slotIndex == 26 && action == net.minecraft.screen.slot.SlotActionType.PICKUP) {
                    VirtualCC.open(serverPlayer, View.MENU); return;
                }
                if (slotIndex >= 27 && slotIndex < slots.size()
                    && (action == net.minecraft.screen.slot.SlotActionType.PICKUP || action == net.minecraft.screen.slot.SlotActionType.QUICK_MOVE)) {
                    Slot clicked = slots.get(slotIndex);
                    if (clicked.hasStack()) VirtualCC.instance().depositStack(serverPlayer, clicked.getStack());
                    sendContentUpdates();
                }
            }
            return;
        }
        if (player instanceof ServerPlayerEntity serverPlayer && action == net.minecraft.screen.slot.SlotActionType.PICKUP) {
            if (view == View.MENU && (slotIndex == 11 || slotIndex == 13)) {
                VirtualCC.open(serverPlayer, slotIndex == 11 ? View.DEPOSIT : View.WITHDRAW); return;
            }
            if (view == View.WITHDRAW && (slotIndex == 10 || slotIndex == 12 || slotIndex == 14 || slotIndex == 16 || slotIndex == 26)) {
                long[] denominations = VirtualCC.instance().withdrawalDenominations();
                if (slotIndex == 10) VirtualCC.instance().withdraw(serverPlayer, denominations[0]);
                else if (slotIndex == 12) VirtualCC.instance().withdraw(serverPlayer, denominations[1]);
                else if (slotIndex == 14) VirtualCC.instance().withdraw(serverPlayer, denominations[2]);
                else if (slotIndex == 16) VirtualCC.instance().withdrawMaximum(serverPlayer);
                else if (slotIndex == 26) { VirtualCC.open(serverPlayer, View.MENU); return; }
                VirtualCC.open(serverPlayer, View.WITHDRAW); return;
            }
            if (view == View.DEPOSIT && slotIndex == 26) { VirtualCC.open(serverPlayer, View.MENU); return; }
        }
        super.onSlotClick(slotIndex, button, action, player);
    }

    @Override public void onClosed(PlayerEntity player) {
        super.onClosed(player);
        if (closed) return;
        closed = true;
        if (player instanceof ServerPlayerEntity serverPlayer && view == View.DEPOSIT) VirtualCC.instance().finishDeposit(serverPlayer, contents);
        else if (view != View.DEPOSIT) returnContents(player);
    }

    private void returnContents(PlayerEntity player) {
        for (int i = 0; i < contents.size(); i++) {
            ItemStack stack = contents.getStack(i);
            if (isControl(i)) { contents.setStack(i, ItemStack.EMPTY); continue; }
            if (!stack.isEmpty()) { contents.setStack(i, ItemStack.EMPTY); player.getInventory().offerOrDrop(stack); }
        }
    }

    private boolean isControl(int i) {
        return view == View.MENU || view == View.WITHDRAW || i == 26;
    }
}
