package dev.accs.virtualcc;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;

/** Guards against Adventure's Gson serializer becoming un-linkable at runtime. */
public final class AdventureSerializerRuntimeTest {
    public static void main(String[] args) {
        String json = GsonComponentSerializer.gson().serialize(MiniMessage.miniMessage().deserialize("<gold>VirtualCC serializer runtime check"));
        if (!json.contains("VirtualCC serializer runtime check") || !json.contains("gold")) {
            throw new AssertionError("Adventure serializer returned unexpected JSON: " + json);
        }
        System.out.println("AdventureSerializerRuntimeTest passed");
    }
}
