package dev.accs.virtualcc;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Server-to-client display state. There are deliberately no client-to-server economy payloads. */
public final class CompanionPayloads {
    public record Balance(long value) implements CustomPayload {
        public static final Id<Balance> ID = new Id<>(Identifier.of("accs", "companion_balance"));
        public static final PacketCodec<RegistryByteBuf, Balance> CODEC = PacketCodec.of(
                (Balance payload, RegistryByteBuf buf) -> buf.writeLong(payload.value),
                (RegistryByteBuf buf) -> {
                    long value = buf.readLong();
                    if (value < 0) throw new IllegalArgumentException("Negative authoritative balance");
                    return new Balance(value);
                });
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    public record KeepInventory(boolean enabled) implements CustomPayload {
        public static final Id<KeepInventory> ID = new Id<>(Identifier.of("accs", "companion_keep_inventory"));
        public static final PacketCodec<RegistryByteBuf, KeepInventory> CODEC = PacketCodec.of(
                (KeepInventory payload, RegistryByteBuf buf) -> buf.writeBoolean(payload.enabled),
                (RegistryByteBuf buf) -> new KeepInventory(buf.readBoolean()));
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    private CompanionPayloads() { }
}
