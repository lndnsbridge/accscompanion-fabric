package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.MarkerCheckProtocol;
import net.accs.resourcepack.common.PackDistributionProtocol;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.util.Language;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.Optional;

public final class ResourcePackClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("ACCSCompanion/ResourcePack");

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
            if (startupManifest.isPresent()) {
                URI uri = startupManifest.get();
                ClientPackInstaller.ensureEnabled(uri)
                        .thenAccept(version -> LOGGER.info("Enabled mandatory ACCS resource pack version {}", version))
                        .exceptionally(failure -> {
                            LOGGER.warn("Could not install the mandatory ACCS resource pack: {}", safeFailure(failure));
                            return null;
                        });
            } else {
                LOGGER.warn("No ACCS resource pack manifest URL is configured; set resource-pack-manifest-url in config/ACCS/companion-client.properties");
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> ClientPackInstaller.enforceRequiredPack());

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
            ClientPackInstaller.ensureEnabled(manifestUri)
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
