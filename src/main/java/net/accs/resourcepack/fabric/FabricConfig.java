package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.ResourcePackConfig;
import net.accs.resourcepack.common.ResourcePackConfigKeys;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;

final class FabricConfig {
    private static final Path PATH = FabricLoader.getInstance().getConfigDir()
            .resolve("ACCS").resolve("resourcepack-fabric.properties");
    private static ResourcePackConfig config;
    private static String packSha1;

    static synchronized void load() throws IOException {
        Files.createDirectories(PATH.getParent());
        Properties p = new Properties();
        if (Files.notExists(PATH)) {
            p.setProperty("required-version", "1.0.0");
            p.setProperty("download-url", "");
            p.setProperty("download-sha1", "");
            try (OutputStream out = Files.newOutputStream(PATH)) {
                p.store(out, "[ACCS] ResourcePack settings. Configure HTTPS URL and SHA-1 for manual delivery.");
            }
        }
        try (InputStream in = Files.newInputStream(PATH)) { p.load(in); }
        String url = p.getProperty("download-url", "").trim();
        URI uri = url.isEmpty() ? null : URI.create(url);
        config = new ResourcePackConfig(ResourcePackConfigKeys.TRANSLATION_KEY,
                p.getProperty("required-version", "1.0.0"), Set.of(), uri, 5000, 1, false);
        packSha1 = p.getProperty("download-sha1", "").trim();
    }

    static ResourcePackConfig config() { return config; }
    static String packSha1() { return packSha1; }
    private FabricConfig() { }
}
