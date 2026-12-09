package dev.accs.virtualcc.mixin;

import dev.accs.virtualcc.VirtualCC;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Mixin(PlayerEntity.class)
public abstract class PlayerEntityMixin {
    @Inject(method = "dropInventory", at = @At("HEAD"), cancellable = true)
    private void accsVirtualCc$filterDeathDrops(CallbackInfo ci) {
        if (!((Object) this instanceof ServerPlayerEntity player) || !VirtualCC.shouldApplyDeathRules(player)) return;

        PlayerInventory inventory = player.getInventory();
        Map<Integer, ItemStack> retained = new HashMap<>();
        for (int slot = 0; slot < inventory.size(); slot++) {
            ItemStack stack = inventory.getStack(slot);
            if (!stack.isEmpty() && VirtualCC.shouldKeepItemOnDeath(player, stack)) {
                retained.put(slot, stack.copy());
                inventory.setStack(slot, ItemStack.EMPTY);
            }
        }

        try {
            ((PlayerEntityAccessor) player).accsVirtualCc$vanishCursedItems();
            inventory.dropAll();
        } finally {
            retained.forEach(inventory::setStack);
            inventory.markDirty();
        }
        ci.cancel();
    }

    @Inject(method = "getXpToDrop", at = @At("HEAD"), cancellable = true)
    private void accsVirtualCc$usePersonalExperienceRule(CallbackInfoReturnable<Integer> cir) {
        if (!((Object) this instanceof ServerPlayerEntity player)) return;
        Optional<Boolean> override = VirtualCC.keepInventoryOverride(player);
        if (override.isEmpty()) return;
        if (override.get()) {
            cir.setReturnValue(0);
        } else if (player.isSpectator()) {
            cir.setReturnValue(0);
        } else {
            cir.setReturnValue((int) Math.min(100L, (long) player.experienceLevel * 7L));
        }
    }
}
