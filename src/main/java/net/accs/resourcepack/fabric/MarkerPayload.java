package net.accs.resourcepack.fabric;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record MarkerPayload(byte[] data) implements CustomPayload {
    public static final Id<MarkerPayload> ID = new Id<>(Identifier.of("accs", "rp_check"));
    public static final PacketCodec<RegistryByteBuf, MarkerPayload> CODEC = PacketCodec.of(
            (MarkerPayload payload, RegistryByteBuf buf) -> buf.writeBytes(payload.data),
            (RegistryByteBuf buf) -> {
                int length = buf.readableBytes();
                if (length > 512) throw new IllegalArgumentException("Marker payload exceeds 512 bytes");
                byte[] data = new byte[length];
                buf.readBytes(data);
                return new MarkerPayload(data);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
