package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.ConnectionSession;
import net.accs.resourcepack.common.VerificationMethod;
import net.accs.resourcepack.common.VerificationResult;
import net.accs.resourcepack.common.VerificationState;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.io.IOException;
import java.util.Optional;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public final class ResourcePackFabric {
    public static void initialize() {
        try {
            FabricConfig.load();
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Could not load config/ACCS/resourcepack-fabric.properties", exception);
        }
        PayloadTypeRegistry.playS2C().register(MarkerPayload.ID, MarkerPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(MarkerPayload.ID, MarkerPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DistributionPayload.ID, DistributionPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DistributionPayload.ID, DistributionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(MarkerPayload.ID, (payload, context) ->
                context.server().execute(() -> FabricSessions.onMarkerResponse(context.player(), payload.data())));
        ServerPlayNetworking.registerGlobalReceiver(DistributionPayload.ID, (payload, context) ->
                context.server().execute(() -> FabricPackDistribution.response(context.player(), payload.data())));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            handler.player.sendMessage(Text.literal("[ACCS ResourcePack] Automatically checking only accs.resourcepack.version for compatibility."), false);
            server.execute(() -> {
                if (!handler.player.isDisconnected()) {
                    try { FabricPackDistribution.begin(handler.player); }
                    catch (IllegalStateException exception) {
                        handler.player.sendMessage(Text.literal(exception.getMessage()), false);
                    }
                }
            });
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            FabricPackDistribution.disconnect(handler.player.getUuid());
            FabricSessions.disconnect(handler.player.getUuid());
        });
        registerCommands();
    }

    private static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(literal("resourcepack")
                        .then(literal("verify").executes(context -> {
                            ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                            ConnectionSession session = ensureSession(player);
                            try {
                                FabricSessions.requestMarkerCheck(player, session);
                                context.getSource().sendFeedback(() -> Text.literal("Requested the ACCS marker from your installed resource pack."), false);
                                return 1;
                            } catch (IllegalStateException exception) {
                                context.getSource().sendError(Text.literal(exception.getMessage()));
                                return 0;
                            }
                        }))
                        .then(literal("delivery").executes(context -> {
                            ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                            try {
                                if (!FabricSessions.deliverPack(player)) {
                                    context.getSource().sendError(Text.literal("Pack delivery is not configured. Set an HTTPS download-url and 40-character download-sha1 in config/ACCS/resourcepack-fabric.properties."));
                                    return 0;
                                }
                                context.getSource().sendFeedback(() -> Text.literal("Minecraft's standard resource pack prompt was sent. A successful load will be recorded for this connection."), false);
                                return 1;
                            } catch (IllegalStateException exception) {
                                context.getSource().sendError(Text.literal("A resource pack verification request is already pending."));
                                return 0;
                            }
                        }))
                        .then(literal("status").executes(context -> {
                            ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                            ConnectionSession session = ensureSession(player);
                            ConnectionSession.Snapshot s = session.snapshot();
                            context.getSource().sendFeedback(() -> Text.literal("State: " + s.state()
                                    + " | Required version: " + s.requiredVersion()
                                    + " | Method: " + s.method().map(Enum::name).orElse("none")), false);
                            return 1;
                        }))));
    }

    private static ConnectionSession ensureSession(ServerPlayerEntity player) {
        ConnectionSession session = FabricSessions.get(player.getUuid());
        return session == null ? FabricSessions.connect(player.getUuid()) : session;
    }
}
