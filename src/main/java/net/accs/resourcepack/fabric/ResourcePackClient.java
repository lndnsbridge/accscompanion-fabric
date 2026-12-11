package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.MarkerCheckProtocol;
import net.accs.resourcepack.common.PackDistributionProtocol;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.util.Language;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

public final class ResourcePackClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("ACCSCompanion/ResourcePack");
    private static final AtomicLong CONNECTION_EPOCH = new AtomicLong();

    @Override
    public void onInitializeClient() {
        PayloadTypeRegistry.playS2C().register(MarkerPayload.ID, MarkerPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(MarkerPayload.ID, MarkerPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DistributionPayload.ID, DistributionPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DistributionPayload.ID, DistributionPayload.CODEC);

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            Optional<URI> startupManifest;
            try { startupManifest = ClientPackConfig.startupManifestUri(); }
            catch (Exception exception) {
                LOGGER.warn("Could not load ACCS Companion client resource pack configuration", exception);
                startupManifest = Optional.empty();
            }
            CompletableFuture<Void> inactive = ClientPackInstaller.deactivate();
            if (startupManifest.isPresent()) {
                URI uri = startupManifest.get();
                inactive.thenCompose(ignored -> ClientPackInstaller.prefetch(uri))
                        .thenAccept(version -> LOGGER.info("Prefetched ACCS resource pack version {}", version))
                        .exceptionally(failure -> {
                            LOGGER.warn("Could not prefetch the ACCS resource pack: {}", safeFailure(failure));
                            return null;
                        });
            }
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> CONNECTION_EPOCH.incrementAndGet());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            CONNECTION_EPOCH.incrementAndGet();
            ClientPackInstaller.deactivate().exceptionally(failure -> {
                LOGGER.warn("Could not deactivate the ACCS resource pack: {}", safeFailure(failure));
                return null;
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(DistributionPayload.ID, (payload, context) -> {
            PackDistributionProtocol.Message offer;
            try { offer = PackDistributionProtocol.decode(payload.data()); }
            catch (IllegalArgumentException ignored) { return; }
            if (offer.kind() != PackDistributionProtocol.OFFER) return;
            URI manifestUri;
            try { manifestUri = URI.create(offer.value()); }
            catch (IllegalArgumentException invalid) {
                context.responseSender().sendPacket(new DistributionPayload(
                        PackDistributionProtocol.failed(offer.requestId(), "invalid manifest URL")));
                return;
            }
            long connectionEpoch = CONNECTION_EPOCH.get();
            ClientPackInstaller.activate(manifestUri, () ->
                            CONNECTION_EPOCH.get() == connectionEpoch && context.client().getNetworkHandler() != null)
                    .whenComplete((version, failure) -> context.client().execute(() -> {
                        if (!ClientPlayNetworking.canSend(DistributionPayload.ID)) return;
                        if (failure == null) {
                            try { ClientPackConfig.rememberSuccessfulManifest(manifestUri); }
                            catch (Exception exception) {
                                LOGGER.warn("Could not remember the ACCS resource pack manifest URL", exception);
                            }
                        }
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
            context.responseSender().sendPacket(new MarkerPayload(
                    MarkerCheckProtocol.response(request.requestId(), value)));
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
