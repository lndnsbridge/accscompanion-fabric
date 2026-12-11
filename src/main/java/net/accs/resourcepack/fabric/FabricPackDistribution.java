package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.ConnectionSession;
import net.accs.resourcepack.common.PackDistributionProtocol;
import net.accs.resourcepack.common.PublishedPackManifest;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

final class FabricPackDistribution {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

    static void begin(ServerPlayerEntity player) {
        if (FabricConfig.manifestUri() == null || !ServerPlayNetworking.canSend(player, DistributionPayload.ID)) {
            ConnectionSession session = FabricSessions.connect(player.getUuid());
            FabricSessions.requestMarkerCheck(player, session);
            return;
        }
        PublishedPackManifest.fetch(HTTP, FabricConfig.manifestUri()).whenComplete((manifest, failure) ->
                player.getServer().execute(() -> {
                    if (player.isDisconnected()) return;
                    if (failure != null) {
                        player.sendMessage(Text.literal("ACCSCompanion | Resource pack manifest is unavailable; using the configured fallback version."), false);
                        ConnectionSession session = FabricSessions.connect(player.getUuid());
                        try { FabricSessions.requestMarkerCheck(player, session); }
                        catch (IllegalStateException exception) { player.sendMessage(Text.literal(exception.getMessage()), false); }
                        return;
                    }
                    FabricConfig.published(manifest);
                    ConnectionSession session = FabricSessions.connect(player.getUuid());
                    UUID requestId = UUID.randomUUID();
                    PENDING.put(player.getUuid(), new Pending(requestId, session.connectionId()));
                    ServerPlayNetworking.send(player, new DistributionPayload(
                            PackDistributionProtocol.offer(requestId, FabricConfig.manifestUri())));
                    player.sendMessage(Text.literal("ACCSCompanion | Checking for resource pack updates."), false);
                    CompletableFuture.delayedExecutor(120, TimeUnit.SECONDS).execute(() -> player.getServer().execute(() -> {
                        if (PENDING.remove(player.getUuid(), new Pending(requestId, session.connectionId())))
                            player.sendMessage(Text.literal("ACCSCompanion | Resource pack update timed out."), false);
                    }));
                }));
    }

    static void response(ServerPlayerEntity player, byte[] data) {
        PackDistributionProtocol.Message message;
        try { message = PackDistributionProtocol.decode(data); }
        catch (IllegalArgumentException ignored) { return; }
        Pending pending = PENDING.get(player.getUuid());
        if (pending == null || !pending.requestId.equals(message.requestId()) || !PENDING.remove(player.getUuid(), pending)) return;
        if (message.kind() == PackDistributionProtocol.FAILED) {
            player.sendMessage(Text.literal("ACCSCompanion | Resource pack update failed: " + message.value()), false);
            return;
        }
        if (message.kind() != PackDistributionProtocol.READY) return;
        ConnectionSession session = FabricSessions.get(player.getUuid());
        if (session == null || !session.connectionId().equals(pending.connectionId)) return;
        FabricSessions.requestMarkerCheck(player, session);
    }

    static void disconnect(UUID playerId) { PENDING.remove(playerId); }

    private record Pending(UUID requestId, UUID connectionId) { }
    private FabricPackDistribution() { }
}
