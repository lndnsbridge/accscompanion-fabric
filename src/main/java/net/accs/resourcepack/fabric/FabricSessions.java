package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.ConnectionSession;
import net.accs.resourcepack.common.MarkerCheckProtocol;
import net.accs.resourcepack.common.ResourcePackConfig;
import net.accs.resourcepack.common.SessionRegistry;
import net.accs.resourcepack.common.VerificationMethod;
import net.accs.resourcepack.common.VerificationResult;
import net.accs.resourcepack.common.VerificationState;
import net.minecraft.network.packet.c2s.common.ResourcePackStatusC2SPacket;
import net.minecraft.network.packet.s2c.common.ResourcePackSendS2CPacket;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;

public final class FabricSessions {
    private static final SessionRegistry SESSIONS = new SessionRegistry();
    private static final Map<UUID, UUID> DELIVERY_PACKS = new ConcurrentHashMap<>();
    private static final Map<UUID, PendingMarker> PENDING_MARKERS = new ConcurrentHashMap<>();

    static ConnectionSession connect(UUID playerId) {
        ConnectionSession session = SESSIONS.connect(playerId, FabricConfig.config().requiredVersion());
        return session;
    }

    static ConnectionSession get(UUID playerId) { return SESSIONS.get(playerId); }

    static void disconnect(UUID playerId) {
        SESSIONS.disconnect(playerId);
        DELIVERY_PACKS.remove(playerId);
        PENDING_MARKERS.remove(playerId);
    }

    static void requestMarkerCheck(ServerPlayerEntity player, ConnectionSession session) {
        if (!ServerPlayNetworking.canSend(player, MarkerPayload.ID))
            throw new IllegalStateException("Install the ACCS ResourcePack client companion to check the marker.");
        session.begin(VerificationMethod.TRANSLATION_MARKER, FabricConfig.config().requireConsent());
        UUID requestId = UUID.randomUUID();
        UUID connectionId = session.connectionId();
        PendingMarker pending = new PendingMarker(requestId, connectionId);
        PENDING_MARKERS.put(player.getUuid(), pending);
        ServerPlayNetworking.send(player, new MarkerPayload(MarkerCheckProtocol.request(requestId)));
        CompletableFuture.delayedExecutor(FabricConfig.config().timeoutMillis(), TimeUnit.MILLISECONDS).execute(() ->
                player.getServer().execute(() -> {
                    if (!PENDING_MARKERS.remove(player.getUuid(), pending)) return;
                    ConnectionSession active = SESSIONS.get(player.getUuid());
                    if (active != null) SESSIONS.complete(player.getUuid(), connectionId,
                            new VerificationResult(VerificationState.TIMEOUT, VerificationMethod.TRANSLATION_MARKER,
                                    Optional.empty(), "No client companion response before timeout"), FabricConfig.config());
                    player.sendMessage(Text.literal("ACCS marker check timed out. Confirm the client companion is installed."), false);
                }));
    }

    static void onMarkerResponse(ServerPlayerEntity player, byte[] data) {
        MarkerCheckProtocol.Message response;
        try { response = MarkerCheckProtocol.decode(data); }
        catch (IllegalArgumentException ignored) { return; }
        if (response.kind() != MarkerCheckProtocol.RESPONSE) return;
        PendingMarker pending = PENDING_MARKERS.get(player.getUuid());
        if (pending == null || !pending.requestId().equals(response.requestId())
                || !PENDING_MARKERS.remove(player.getUuid(), pending)) return;
        ConnectionSession session = SESSIONS.get(player.getUuid());
        if (session == null) return;
        VerificationResult result = new VerificationResult(VerificationState.VERIFIED,
                VerificationMethod.TRANSLATION_MARKER, Optional.of(response.value()), "Client marker response");
        if (SESSIONS.complete(player.getUuid(), pending.connectionId(), result, FabricConfig.config())) {
            boolean verified = session.snapshot().state() == VerificationState.VERIFIED;
            String clientVersion = response.value().isBlank() ? "not detected" : response.value();
            Text message = Text.literal("ACCS").formatted(Formatting.GOLD, Formatting.BOLD)
                    .append(Text.literal("Companion").formatted(Formatting.WHITE, Formatting.BOLD))
                    .append(Text.literal(" | ").formatted(Formatting.WHITE))
                    .append(Text.literal("Client mod detected. Resource pack version: " + clientVersion
                            + (verified ? " (current)." : " (required: " + FabricConfig.config().requiredVersion() + ")."))
                            .formatted(verified ? Formatting.GREEN : Formatting.YELLOW));
            player.sendMessage(message, false);
        }
    }

    static boolean deliverPack(ServerPlayerEntity player) {
        ResourcePackConfig config = FabricConfig.config();
        String hash = FabricConfig.packSha1();
        if (config.downloadUri() == null || !hash.matches("(?i)[0-9a-f]{40}")) return false;
        ConnectionSession session = SESSIONS.get(player.getUuid());
        if (session == null) session = connect(player.getUuid());
        session.begin(VerificationMethod.VANILLA_RESOURCE_PACK);
        UUID packId = UUID.randomUUID();
        DELIVERY_PACKS.put(player.getUuid(), packId);
        UUID connectionId = session.connectionId();
        player.networkHandler.sendPacket(new ResourcePackSendS2CPacket(packId,
                config.downloadUri().toString(), hash, false,
                Optional.of(Text.literal("ACCS ResourcePack " + config.requiredVersion()))));
        CompletableFuture.delayedExecutor(config.timeoutMillis(), TimeUnit.MILLISECONDS).execute(() -> {
            if (!DELIVERY_PACKS.remove(player.getUuid(), packId)) return;
            ConnectionSession active = SESSIONS.get(player.getUuid());
            if (active != null) SESSIONS.complete(player.getUuid(), connectionId,
                    new VerificationResult(VerificationState.TIMEOUT, VerificationMethod.VANILLA_RESOURCE_PACK,
                            Optional.empty(), "No pack status response before timeout"), config);
        });
        return true;
    }

    public static void onPackStatus(ServerPlayerEntity player, ResourcePackStatusC2SPacket packet) {
        UUID expectedPack = DELIVERY_PACKS.get(player.getUuid());
        if (expectedPack == null || !expectedPack.equals(packet.id())) return;
        if (packet.status() == ResourcePackStatusC2SPacket.Status.SUCCESSFULLY_LOADED) {
            DELIVERY_PACKS.remove(player.getUuid(), expectedPack);
            ConnectionSession session = SESSIONS.get(player.getUuid());
            if (session != null) SESSIONS.complete(player.getUuid(), session.connectionId(),
                    VerificationResult.verified(VerificationMethod.VANILLA_RESOURCE_PACK,
                            FabricConfig.config().requiredVersion()), FabricConfig.config());
        } else if (packet.status().hasFinished()) {
            DELIVERY_PACKS.remove(player.getUuid(), expectedPack);
            ConnectionSession session = SESSIONS.get(player.getUuid());
            if (session != null) SESSIONS.complete(player.getUuid(), session.connectionId(),
                    new VerificationResult(VerificationState.INCONCLUSIVE, VerificationMethod.VANILLA_RESOURCE_PACK,
                            Optional.empty(), packet.status().name()), FabricConfig.config());
        }
    }

    private FabricSessions() { }
    private record PendingMarker(UUID requestId, UUID connectionId) { }
}
