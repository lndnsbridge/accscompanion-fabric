package net.accs.resourcepack.fabric.mixin;

import net.accs.resourcepack.fabric.FabricSessions;
import net.minecraft.network.packet.c2s.common.ResourcePackStatusC2SPacket;
import net.minecraft.server.network.ServerCommonNetworkHandler;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonNetworkHandler.class)
abstract class ResourcePackStatusMixin {
    @Shadow public abstract void onResourcePackStatus(ResourcePackStatusC2SPacket packet);

    @Inject(method = "onResourcePackStatus", at = @At("HEAD"))
    private void accs$observeDeliveryStatus(ResourcePackStatusC2SPacket packet, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayNetworkHandler handler)
            FabricSessions.onPackStatus(handler.player, packet);
    }
}
