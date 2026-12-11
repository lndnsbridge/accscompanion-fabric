package net.accs.resourcepack.fabric;

import net.accs.resourcepack.common.ResourcePackConfig;
import net.accs.resourcepack.common.ResourcePackConfigKeys;
import net.accs.resourcepack.common.PublishedPackManifest;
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
    private static URI manifestUri;
    private static volatile PublishedPackManifest published;

    static synchronized void load() throws IOException {
        Files.createDirectories(PATH.getParent());
        Properties p = new Properties();
        if (Files.notExists(PATH)) {
            p.setProperty("required-version", "1.0.0");
            p.setProperty("download-url", "");
            p.setProperty("download-sha1", "");
            p.setProperty("manifest-url", "");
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
        String manifest = p.getProperty("manifest-url", "").trim();
        manifestUri = manifest.isEmpty() ? null : URI.create(manifest);
    }

    static ResourcePackConfig config() {
        PublishedPackManifest value = published;
        return value == null ? config : new ResourcePackConfig(ResourcePackConfigKeys.TRANSLATION_KEY,
                value.version(), Set.of(), value.downloadUri(), config.timeoutMillis(), config.maxRetries(), false);
    }
    static String packSha1() { return published == null ? packSha1 : published.sha1(); }
    static URI manifestUri() { return manifestUri; }
    static void published(PublishedPackManifest value) { published = value; }
    private FabricConfig() { }
}
