package net.accs.resourcepack.fabric;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

final class ClientPackConfig {
    private static final Path PATH = FabricLoader.getInstance().getConfigDir()
            .resolve("ACCS").resolve("companion-client.properties");
    private static final String MANIFEST = "resource-pack-manifest-url";
    private static final String LAST_MANIFEST = "last-successful-resource-pack-manifest-url";

    static synchronized Optional<URI> startupManifestUri() throws IOException {
        Properties properties = load();
        String configured = properties.getProperty(MANIFEST, "").trim();
        String remembered = properties.getProperty(LAST_MANIFEST, "").trim();
        String value = configured.isEmpty() ? remembered : configured;
        if (value.isEmpty()) return Optional.empty();
        try { return Optional.of(URI.create(value)); }
        catch (IllegalArgumentException exception) {
            throw new IOException("Invalid resource pack manifest URL in " + PATH, exception);
        }
    }

    static synchronized void rememberSuccessfulManifest(URI uri) throws IOException {
        Properties properties = load();
        if (!properties.getProperty(MANIFEST, "").trim().isEmpty()) return;
        properties.setProperty(LAST_MANIFEST, uri.toString());
        store(properties);
    }

    private static Properties load() throws IOException {
        Files.createDirectories(PATH.getParent());
        Properties properties = new Properties();
        if (Files.exists(PATH)) {
            try (InputStream input = Files.newInputStream(PATH)) { properties.load(input); }
        } else {
            properties.setProperty(MANIFEST, "");
            properties.setProperty(LAST_MANIFEST, "");
            store(properties);
        }
        return properties;
    }

    private static void store(Properties properties) throws IOException {
        try (OutputStream output = Files.newOutputStream(PATH)) {
            properties.store(output, "ACCS Companion client settings. Set the manifest URL so the mandatory pack is installed on game launch.");
        }
    }

    private ClientPackConfig() { }
}
