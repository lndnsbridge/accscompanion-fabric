package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.MarkerCheckProtocol;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.util.Language;

public final class ResourcePackClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        PayloadTypeRegistry.playS2C().register(MarkerPayload.ID, MarkerPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(MarkerPayload.ID, MarkerPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(MarkerPayload.ID, (payload, context) -> {
            MarkerCheckProtocol.Message request;
            try { request = MarkerCheckProtocol.decode(payload.data()); }
            catch (IllegalArgumentException ignored) { return; }
            if (request.kind() != MarkerCheckProtocol.REQUEST) return;
            context.client().execute(() -> {
                Language language = Language.getInstance();
                String value = language.hasTranslation("accs.resourcepack.version")
                        ? language.get("accs.resourcepack.version") : "";
                byte[] response = MarkerCheckProtocol.response(request.requestId(), value);
                if (ClientPlayNetworking.canSend(MarkerPayload.ID))
                    ClientPlayNetworking.send(new MarkerPayload(response));
            });
        });
    }
}
