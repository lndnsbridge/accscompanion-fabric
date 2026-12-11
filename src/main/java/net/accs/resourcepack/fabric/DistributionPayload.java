package net.accs.resourcepack.fabric;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record DistributionPayload(byte[] data) implements CustomPayload {
    public static final Id<DistributionPayload> ID = new Id<>(Identifier.of("accs", "pack_distribution"));
    public static final PacketCodec<RegistryByteBuf, DistributionPayload> CODEC = PacketCodec.of(
            (payload, buffer) -> buffer.writeBytes(payload.data),
            buffer -> {
                int length = buffer.readableBytes();
                if (length > 1024) throw new IllegalArgumentException("Distribution payload exceeds 1024 bytes");
                byte[] data = new byte[length]; buffer.readBytes(data); return new DistributionPayload(data);
            });
    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
