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
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ClientPackInstaller {
    private static final String PREFIX = "ACCS Companion ResourcePack ";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final Map<URI, CompletableFuture<CachedPack>> IN_FLIGHT = new ConcurrentHashMap<>();
    private static URI requiredManifestUri;
    private static Path requiredPackPath;
    private static String requiredProfileId;
    private static CompletableFuture<String> ensureInFlight;
    private static URI ensureInFlightUri;
    private static long retryAfterNanos;

    static synchronized CompletableFuture<String> ensureEnabled(URI manifestUri) {
        requiredManifestUri = manifestUri;
        if (ensureInFlight != null) {
            if (manifestUri.equals(ensureInFlightUri)) return ensureInFlight;
            return ensureInFlight.handle((ignored, failure) -> null)
                    .thenCompose(ignored -> ensureEnabled(manifestUri));
        }
        CompletableFuture<String> created = load(manifestUri).thenCompose(ClientPackInstaller::enable);
        ensureInFlight = created;
        ensureInFlightUri = manifestUri;
        created.whenComplete((version, failure) -> {
            synchronized (ClientPackInstaller.class) {
                if (failure == null) retryAfterNanos = 0;
                else retryAfterNanos = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                if (ensureInFlight == created) {
                    ensureInFlight = null;
                    ensureInFlightUri = null;
                }
            }
        });
        return created;
    }

    static void enforceRequiredPack() {
        URI manifestUri;
        Path packPath;
        String profileId;
        synchronized (ClientPackInstaller.class) {
            manifestUri = requiredManifestUri;
            packPath = requiredPackPath;
            profileId = requiredProfileId;
            if (manifestUri == null || ensureInFlight != null || System.nanoTime() < retryAfterNanos) return;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        ResourcePackManager manager = client.getResourcePackManager();
        if (packPath == null || !Files.isRegularFile(packPath)
                || profileId == null || !manager.getEnabledIds().contains(profileId)) {
            ensureEnabled(manifestUri);
        }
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

    private static CompletableFuture<String> enable(CachedPack cached) {
        CompletableFuture<String> result = new CompletableFuture<>();
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            try {
                ResourcePackManager manager = client.getResourcePackManager();
                manager.scanPacks();
                String id = profileId(cached.path());
                if (!manager.hasProfile(id))
                    throw new IllegalStateException("downloaded pack was not discovered by Minecraft");
                synchronized (ClientPackInstaller.class) {
                    requiredPackPath = cached.path();
                    requiredProfileId = id;
                }
                List<String> enabled = new ArrayList<>(manager.getEnabledIds());
                enabled.removeIf(ClientPackInstaller::isCompanionPack);
                enabled.add(id);
                manager.setEnabledProfiles(enabled);
                syncOptions(client, manager);
                client.options.write();
                String active = Language.getInstance().hasTranslation("accs.resourcepack.version")
                        ? Language.getInstance().get("accs.resourcepack.version") : "";
                if (cached.manifest().version().equals(active)) {
                    removeOldPacks(client.getResourcePackDir(), cached.path());
                    result.complete(active);
                    return;
                }
                client.reloadResources().whenComplete((ignored, failure) -> client.execute(() -> {
                    if (failure != null) {
                        result.completeExceptionally(failure);
                    } else {
                        String loadedVersion = Language.getInstance().hasTranslation("accs.resourcepack.version")
                                ? Language.getInstance().get("accs.resourcepack.version") : "";
                        if (!cached.manifest().version().equals(loadedVersion)) {
                            result.completeExceptionally(new IllegalStateException(
                                    "loaded pack marker did not match " + cached.manifest().version()));
                        } else {
                            removeOldPacks(client.getResourcePackDir(), cached.path());
                            result.complete(loadedVersion);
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
