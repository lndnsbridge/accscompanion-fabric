package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.MarkerCheckProtocol;
import net.accs.resourcepack.common.PackDistributionProtocol;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.util.Language;

public final class ResourcePackClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        PayloadTypeRegistry.playS2C().register(MarkerPayload.ID, MarkerPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(MarkerPayload.ID, MarkerPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DistributionPayload.ID, DistributionPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DistributionPayload.ID, DistributionPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(DistributionPayload.ID, (payload, context) -> {
            PackDistributionProtocol.Message offer;
            try { offer = PackDistributionProtocol.decode(payload.data()); }
            catch (IllegalArgumentException ignored) { return; }
            if (offer.kind() != PackDistributionProtocol.OFFER) return;
            java.net.URI manifestUri;
            try { manifestUri = java.net.URI.create(offer.value()); }
            catch (IllegalArgumentException invalid) {
                context.responseSender().sendPacket(new DistributionPayload(
                        PackDistributionProtocol.failed(offer.requestId(), "invalid manifest URL")));
                return;
            }
            ClientPackInstaller.install(manifestUri).whenComplete((version, failure) -> context.client().execute(() -> {
                if (!ClientPlayNetworking.canSend(DistributionPayload.ID)) return;
                byte[] response = failure == null
                        ? PackDistributionProtocol.ready(offer.requestId(), version)
                        : PackDistributionProtocol.failed(offer.requestId(), safeFailure(failure));
                ClientPlayNetworking.send(new DistributionPayload(response));
            }));
        });
        ClientPlayNetworking.registerGlobalReceiver(MarkerPayload.ID, (payload, context) -> {
            MarkerCheckProtocol.Message request;
            try { request = MarkerCheckProtocol.decode(payload.data()); }
            catch (IllegalArgumentException ignored) { return; }
            if (request.kind() != MarkerCheckProtocol.REQUEST) return;
            Language language = Language.getInstance();
            String value = language.hasTranslation("accs.resourcepack.version")
                    ? language.get("accs.resourcepack.version") : "";
            byte[] response = MarkerCheckProtocol.response(request.requestId(), value);
            context.responseSender().sendPacket(new MarkerPayload(response));
        });
    }

    private static String safeFailure(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) cause = cause.getCause();
        String message = cause.getMessage();
        if (message == null || message.isBlank()) message = cause.getClass().getSimpleName();
        message = message.replaceAll("[\\r\\n\\p{Cntrl}]", " ").trim();
        return message.substring(0, Math.min(200, message.length()));
    }
}
