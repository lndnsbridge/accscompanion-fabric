package net.accs.resourcepack.common;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class PackDistributionProtocol {
    public static final int OFFER = 1;
    public static final int READY = 2;
    public static final int FAILED = 3;
    public static final int MAX_BYTES = 1024;
    private static final int VERSION = 1;

    public static byte[] offer(UUID requestId, URI manifestUri) { return encode(new Message(OFFER, requestId, manifestUri.toString())); }
    public static byte[] ready(UUID requestId, String version) { return encode(new Message(READY, requestId, version)); }
    public static byte[] failed(UUID requestId, String reason) { return encode(new Message(FAILED, requestId, reason)); }

    public static Message decode(byte[] bytes) {
        if (bytes == null || bytes.length < 19 || bytes.length > MAX_BYTES) throw new IllegalArgumentException("invalid distribution message size");
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (input.readUnsignedByte() != VERSION) throw new IllegalArgumentException("unsupported distribution protocol");
            int kind = input.readUnsignedByte();
            UUID requestId = new UUID(input.readLong(), input.readLong());
            int length = input.readUnsignedShort();
            if (length < 1 || length > 900 || length != input.available()) throw new IllegalArgumentException("invalid distribution value size");
            String value = new String(input.readNBytes(length), StandardCharsets.UTF_8);
            if (kind < OFFER || kind > FAILED || value.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("invalid distribution message");
            return new Message(kind, requestId, value);
        } catch (java.io.IOException exception) {
            throw new IllegalArgumentException("malformed distribution message", exception);
        }
    }

    private static byte[] encode(Message message) {
        try {
            byte[] value = message.value().getBytes(StandardCharsets.UTF_8);
            if (value.length < 1 || value.length > 900) throw new IllegalArgumentException("distribution value is too long");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeByte(VERSION); output.writeByte(message.kind());
                output.writeLong(message.requestId().getMostSignificantBits()); output.writeLong(message.requestId().getLeastSignificantBits());
                output.writeShort(value.length); output.write(value);
            }
            return bytes.toByteArray();
        } catch (java.io.IOException exception) { throw new IllegalStateException(exception); }
    }

    public record Message(int kind, UUID requestId, String value) { }
    private PackDistributionProtocol() { }
}
