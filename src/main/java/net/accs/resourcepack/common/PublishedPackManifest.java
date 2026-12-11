package net.accs.resourcepack.common;

import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;

public record PublishedPackManifest(String version, URI downloadUri, String sha1, String sha256, long bytes) {
    public static final long MAX_BYTES = 256L * 1024L * 1024L;

    public PublishedPackManifest {
        version = ResourcePackConfig.validatePublishedVersion(version);
        if (downloadUri == null || downloadUri.getHost() == null || !isAllowedUri(downloadUri))
            throw new IllegalArgumentException("download-url must use HTTPS");
        sha1 = validateHash(sha1, 40, "sha1");
        sha256 = validateHash(sha256, 64, "sha256");
        if (bytes < 1 || bytes > MAX_BYTES) throw new IllegalArgumentException("invalid resource pack size");
    }

    public static CompletableFuture<PublishedPackManifest> fetch(HttpClient client, URI manifestUri) {
        if (manifestUri == null || manifestUri.getHost() == null || !isAllowedUri(manifestUri))
            return CompletableFuture.failedFuture(new IllegalArgumentException("manifest URL must use HTTPS"));
        HttpRequest request = HttpRequest.newBuilder(manifestUri).timeout(Duration.ofSeconds(15))
                .header("Accept", "text/plain").GET().build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() != 200) throw new IllegalStateException("manifest HTTP " + response.statusCode());
                    return parse(response.body());
                });
    }

    public static PublishedPackManifest parse(String body) {
        try {
            Properties properties = new Properties();
            properties.load(new StringReader(body));
            return new PublishedPackManifest(properties.getProperty("version"),
                    URI.create(properties.getProperty("download-url", "")),
                    properties.getProperty("sha1"), properties.getProperty("sha256"),
                    Long.parseLong(properties.getProperty("bytes", "0")));
        } catch (Exception exception) {
            throw new IllegalArgumentException("invalid published resource pack manifest", exception);
        }
    }

    private static boolean isAllowedUri(URI uri) {
        if ("https".equalsIgnoreCase(uri.getScheme())) return true;
        String host = uri.getHost();
        return "http".equalsIgnoreCase(uri.getScheme())
                && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host));
    }

    private static String validateHash(String value, int length, String field) {
        if (value == null || !value.matches("(?i)[0-9a-f]{" + length + "}"))
            throw new IllegalArgumentException("invalid " + field);
        return value.toLowerCase(java.util.Locale.ROOT);
    }
}
