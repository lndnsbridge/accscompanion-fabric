package net.accs.resourcepack.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.accs.resourcepack.common.PublishedPackManifest;
import net.minecraft.client.MinecraftClient;
import net.minecraft.resource.ResourcePackManager;
import net.minecraft.resource.ResourcePackProfile;
import net.minecraft.util.Language;

import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ClientPackInstaller {
    private static final String PREFIX = "ACCS Companion ResourcePack ";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    static CompletableFuture<String> install(java.net.URI manifestUri) {
        return PublishedPackManifest.fetch(HTTP, manifestUri).thenCompose(manifest ->
                CompletableFuture.supplyAsync(() -> download(manifest)).thenCompose(path -> enable(path, manifest)));
    }

    private static Path download(PublishedPackManifest manifest) {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            Path directory = client.getResourcePackDir();
            Files.createDirectories(directory);
            Path target = directory.resolve(PREFIX + manifest.version() + ".zip");
            if (Files.isRegularFile(target) && digest(target).equalsIgnoreCase(manifest.sha256())) {
                validatePack(target, manifest.version());
                return target;
            }
            Path temporary = Files.createTempFile(directory, ".accs-pack-", ".tmp");
            try {
                HttpRequest request = HttpRequest.newBuilder(manifest.downloadUri()).timeout(Duration.ofMinutes(2)).GET().build();
                HttpResponse<InputStream> response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
                if (response.statusCode() != 200) throw new IllegalStateException("download HTTP " + response.statusCode());
                long written = 0;
                try (InputStream input = response.body(); var output = Files.newOutputStream(temporary)) {
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = input.read(buffer)) >= 0) {
                        written += count;
                        if (written > PublishedPackManifest.MAX_BYTES || written > manifest.bytes())
                            throw new IllegalStateException("download exceeded the published size");
                        output.write(buffer, 0, count);
                    }
                }
                if (written != manifest.bytes()) throw new IllegalStateException("download size did not match the manifest");
                if (!digest(temporary).equalsIgnoreCase(manifest.sha256())) throw new IllegalStateException("download SHA-256 did not match");
                validatePack(temporary, manifest.version());
                try { Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException ignored) { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING); }
                return target;
            } finally { Files.deleteIfExists(temporary); }
        } catch (Exception exception) { throw new java.util.concurrent.CompletionException(exception); }
    }

    private static CompletableFuture<String> enable(Path pack, PublishedPackManifest manifest) {
        CompletableFuture<String> result = new CompletableFuture<>();
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            try {
                ResourcePackManager manager = client.getResourcePackManager();
                manager.scanPacks();
                String id = "file/" + pack.getFileName();
                if (!manager.hasProfile(id)) throw new IllegalStateException("downloaded pack was not discovered by Minecraft");
                List<String> enabled = new ArrayList<>(manager.getEnabledIds());
                enabled.removeIf(value -> value.startsWith("file/" + PREFIX));
                enabled.add(id);
                manager.setEnabledProfiles(enabled);
                client.options.resourcePacks.clear();
                client.options.incompatibleResourcePacks.clear();
                for (ResourcePackProfile profile : manager.getEnabledProfiles()) {
                    if (profile.isPinned()) continue;
                    client.options.resourcePacks.add(profile.getId());
                    if (!profile.getCompatibility().isCompatible()) client.options.incompatibleResourcePacks.add(profile.getId());
                }
                client.options.write();
                client.reloadResources().whenComplete((ignored, failure) -> client.execute(() -> {
                    if (failure != null) result.completeExceptionally(failure);
                    else {
                        String active = Language.getInstance().hasTranslation("accs.resourcepack.version")
                                ? Language.getInstance().get("accs.resourcepack.version") : "";
                        if (!manifest.version().equals(active))
                            result.completeExceptionally(new IllegalStateException("loaded pack marker did not match " + manifest.version()));
                        else {
                            removeOldPacks(client.getResourcePackDir(), pack);
                            result.complete(active);
                        }
                    }
                }));
            } catch (Exception exception) { result.completeExceptionally(exception); }
        });
        return result;
    }

    private static void validatePack(Path path, String version) throws Exception {
        try (ZipFile archive = new ZipFile(path.toFile())) {
            if (archive.getEntry("pack.mcmeta") == null) throw new IllegalStateException("resource pack has no pack.mcmeta");
            ZipEntry languageEntry = archive.getEntry("assets/minecraft/lang/en_us.json");
            if (languageEntry == null) throw new IllegalStateException("resource pack has no en_us language file");
            try (var reader = new java.io.InputStreamReader(archive.getInputStream(languageEntry), java.nio.charset.StandardCharsets.UTF_8)) {
                JsonObject language = JsonParser.parseReader(reader).getAsJsonObject();
                if (!language.has("accs.resourcepack.version") || !version.equals(language.get("accs.resourcepack.version").getAsString()))
                    throw new IllegalStateException("resource pack version marker is missing or incorrect");
            }
        }
    }

    private static String digest(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 * 1024]; int count;
            while ((count = input.read(buffer)) >= 0) digest.update(buffer, 0, count);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void removeOldPacks(Path directory, Path current) {
        try (var stream = Files.list(directory)) {
            stream.filter(path -> !path.equals(current) && path.getFileName().toString().startsWith(PREFIX)
                    && path.getFileName().toString().endsWith(".zip")).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (Exception ignored) { }
            });
        } catch (Exception ignored) { }
    }

    private ClientPackInstaller() { }
}
