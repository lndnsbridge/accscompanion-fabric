package dev.accs.virtualcc;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.text.Text;

final class VirtualMessages {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final GsonComponentSerializer GSON = GsonComponentSerializer.gson();
    private VirtualMessages() { }
    static Text text(ServerPlayerEntity player, String template, String... replacements) {
        return text(player.getRegistryManager(), template, replacements);
    }
    static Text text(RegistryWrapper.WrapperLookup registries, String template, String... replacements) {
        String out = template;
        for (int i = 0; i + 1 < replacements.length; i += 2) out = out.replace("{" + replacements[i] + "}", replacements[i + 1]);
        try {
            String json = GSON.serialize(MM.deserialize(out));
            return Text.Serialization.fromJson(json, registries);
        } catch (RuntimeException e) { return Text.literal("ACCSVirtualCC: " + out.replaceAll("<[^>]*>", "")); }
    }
    static void send(ServerPlayerEntity player, String template, String... replacements) {
        if (template != null && !template.isEmpty()) player.sendMessage(text(player, template, replacements), false);
    }
}
