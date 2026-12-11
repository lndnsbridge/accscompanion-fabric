package net.accs.resourcepack.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.accs.resourcepack.common.PublishedPackManifest;
import net.minecraft.client.MinecraftClient;
import net.minecraft.resource.ResourcePackManager;
import net.minecraft.resource.ResourcePackProfile;
import net.minecraft.util.Language;

import java.io.InputStream;
import java.net.URI;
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
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ClientPackInstaller {
    private static final String PREFIX = "ACCS Companion ResourcePack ";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final Map<URI, CompletableFuture<CachedPack>> IN_FLIGHT = new ConcurrentHashMap<>();

    static CompletableFuture<String> prefetch(URI manifestUri) {
        return load(manifestUri).thenCompose(cached -> discover(cached.path())
                .thenApply(ignored -> cached.manifest().version()));
    }

    static CompletableFuture<String> activate(URI manifestUri, BooleanSupplier connectionIsCurrent) {
        return load(manifestUri).thenCompose(cached -> enable(cached, connectionIsCurrent));
    }

    static CompletableFuture<Void> deactivate() {
        CompletableFuture<Void> result = new CompletableFuture<>();
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            try {
                ResourcePackManager manager = client.getResourcePackManager();
                manager.scanPacks();
                List<String> enabled = new ArrayList<>(manager.getEnabledIds());
                boolean changed = enabled.removeIf(ClientPackInstaller::isCompanionPack);
                if (!changed) {
                    result.complete(null);
                    return;
                }
                manager.setEnabledProfiles(enabled);
                syncOptions(client, manager);
                client.options.write();
                client.reloadResources().whenComplete((ignored, failure) -> {
                    if (failure == null) result.complete(null);
                    else result.completeExceptionally(failure);
                });
            } catch (Exception exception) {
                result.completeExceptionally(exception);
            }
        });
        return result;
    }

    private static synchronized CompletableFuture<CachedPack> load(URI manifestUri) {
        CompletableFuture<CachedPack> existing = IN_FLIGHT.get(manifestUri);
        if (existing != null) return existing;
        CompletableFuture<CachedPack> created = PublishedPackManifest.fetch(HTTP, manifestUri)
                .thenCompose(manifest -> CompletableFuture.supplyAsync(() ->
                        new CachedPack(manifest, download(manifest))));
        IN_FLIGHT.put(manifestUri, created);
        created.whenComplete((value, failure) -> {
            synchronized (ClientPackInstaller.class) {
                IN_FLIGHT.remove(manifestUri, created);
            }
        });
        return created;
    }

    private static Path download(PublishedPackManifest manifest) {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            Path directory = client.getResourcePackDir();
            Files.createDirectories(directory);
            Path target = directory.resolve(PREFIX + manifest.sha256().substring(0, 16) + ".zip");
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
                if (!digest(temporary).equalsIgnoreCase(manifest.sha256()))
                    throw new IllegalStateException("download SHA-256 did not match");
                validatePack(temporary, manifest.version());
                try { Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return target;
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (Exception exception) {
            throw new CompletionException(exception);
        }
    }

    private static CompletableFuture<Void> discover(Path pack) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            try {
                ResourcePackManager manager = client.getResourcePackManager();
                manager.scanPacks();
                if (!manager.hasProfile(profileId(pack)))
                    throw new IllegalStateException("downloaded pack was not discovered by Minecraft");
                result.complete(null);
            } catch (Exception exception) {
                result.completeExceptionally(exception);
            }
        });
        return result;
    }

    private static CompletableFuture<String> enable(CachedPack cached, BooleanSupplier connectionIsCurrent) {
        CompletableFuture<String> result = new CompletableFuture<>();
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            try {
                if (!connectionIsCurrent.getAsBoolean())
                    throw new IllegalStateException("ACCS connection ended before resource pack activation");
                ResourcePackManager manager = client.getResourcePackManager();
                manager.scanPacks();
                String id = profileId(cached.path());
                if (!manager.hasProfile(id))
                    throw new IllegalStateException("downloaded pack was not discovered by Minecraft");
                List<String> enabled = new ArrayList<>(manager.getEnabledIds());
                enabled.removeIf(ClientPackInstaller::isCompanionPack);
                enabled.add(id);
                manager.setEnabledProfiles(enabled);
                syncOptions(client, manager);
                client.options.write();
                client.reloadResources().whenComplete((ignored, failure) -> client.execute(() -> {
                    if (failure != null) {
                        result.completeExceptionally(failure);
                    } else if (!connectionIsCurrent.getAsBoolean()) {
                        result.completeExceptionally(new IllegalStateException("ACCS connection ended during resource pack activation"));
                    } else {
                        String active = Language.getInstance().hasTranslation("accs.resourcepack.version")
                                ? Language.getInstance().get("accs.resourcepack.version") : "";
                        if (!cached.manifest().version().equals(active)) {
                            result.completeExceptionally(new IllegalStateException(
                                    "loaded pack marker did not match " + cached.manifest().version()));
                        } else {
                            removeOldPacks(client.getResourcePackDir(), cached.path());
                            result.complete(active);
                        }
                    }
                }));
            } catch (Exception exception) {
                result.completeExceptionally(exception);
            }
        });
        return result;
    }

    private static void syncOptions(MinecraftClient client, ResourcePackManager manager) {
        client.options.resourcePacks.clear();
        client.options.incompatibleResourcePacks.clear();
        for (ResourcePackProfile profile : manager.getEnabledProfiles()) {
            if (profile.isPinned()) continue;
            client.options.resourcePacks.add(profile.getId());
            if (!profile.getCompatibility().isCompatible())
                client.options.incompatibleResourcePacks.add(profile.getId());
        }
    }

    private static String profileId(Path pack) {
        return "file/" + pack.getFileName();
    }

    private static boolean isCompanionPack(String value) {
        return value.startsWith("file/" + PREFIX);
    }

    private static void validatePack(Path path, String version) throws Exception {
        try (ZipFile archive = new ZipFile(path.toFile())) {
            if (archive.getEntry("pack.mcmeta") == null)
                throw new IllegalStateException("resource pack has no pack.mcmeta");
            ZipEntry languageEntry = archive.getEntry("assets/minecraft/lang/en_us.json");
            if (languageEntry == null)
                throw new IllegalStateException("resource pack has no en_us language file");
            try (var reader = new java.io.InputStreamReader(archive.getInputStream(languageEntry),
                    java.nio.charset.StandardCharsets.UTF_8)) {
                JsonObject language = JsonParser.parseReader(reader).getAsJsonObject();
                if (!language.has("accs.resourcepack.version")
                        || !version.equals(language.get("accs.resourcepack.version").getAsString()))
                    throw new IllegalStateException("resource pack version marker is missing or incorrect");
            }
        }
    }

    private static String digest(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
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

    private record CachedPack(PublishedPackManifest manifest, Path path) { }
    private ClientPackInstaller() { }
}
