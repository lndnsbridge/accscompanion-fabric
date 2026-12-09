package net.accs.resourcepack.fabric;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;

/** Keeps dedicated-server references out of the client entrypoint classloader path. */
public final class ResourcePackFabricEntrypoint implements ModInitializer {
    @Override
    public void onInitialize() {
        if (FabricLoader.getInstance().getEnvironmentType() != EnvType.SERVER) return;
        try {
            Class<?> initializer = Class.forName("net.accs.resourcepack.fabric.ResourcePackFabric");
            initializer.getMethod("initialize").invoke(null);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Could not initialize ACCS ResourcePack server integration", exception);
        }
    }
}
