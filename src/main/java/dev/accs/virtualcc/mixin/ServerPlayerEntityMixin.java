package dev.accs.virtualcc.mixin;

import dev.accs.virtualcc.VirtualCC;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayerEntity.class)
public abstract class ServerPlayerEntityMixin {
    @Inject(method = "copyFrom", at = @At("TAIL"))
    private void accsVirtualCc$copyRetainedInventory(ServerPlayerEntity oldPlayer, boolean alive, CallbackInfo ci) {
        if (alive || !VirtualCC.shouldApplyDeathRules(oldPlayer)) return;

        ServerPlayerEntity player = (ServerPlayerEntity) (Object) this;
        player.getInventory().clone(oldPlayer.getInventory());

        var override = VirtualCC.keepInventoryOverride(oldPlayer);
        if (override.isPresent()) {
            if (override.get()) {
                player.experienceLevel = oldPlayer.experienceLevel;
                player.totalExperience = oldPlayer.totalExperience;
                player.experienceProgress = oldPlayer.experienceProgress;
            } else {
                player.experienceLevel = 0;
                player.totalExperience = 0;
                player.experienceProgress = 0.0F;
            }
        }
    }
}
