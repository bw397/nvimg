package com.github.bw397;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import javax.net.ssl.SSLHandshakeException;

/**
 * A release on GitHub of Neovim or of nvimg itself, built for this system.
 *
 * @param version such as {@code v0.12.0}
 * @param sha256 of the archive, or empty: GitHub has none for releases before mid-2025
 */
record GitHubRelease(String version, URI archive, long size, String sha256)
        implements Comparable<GitHubRelease> {
    private static final Comparator<String> BY_VERSION =
            (a, b) -> Arrays.compare(numbers(a), numbers(b));

    private static int[] numbers(String version) {
        return Arrays.stream(version.substring(1).split("\\.")).mapToInt(Integer::parseInt).toArray();
    }

    static int compare(String version, String other) {
        return BY_VERSION.compare(version, other);
    }

    @Override
    public int compareTo(GitHubRelease other) {
        return compare(version, other.version);
    }

    // ---- Listing ----

    /**
     * Asks GitHub for the releases that can be installed, newest first.
     *
     * @param repository such as {@code neovim/neovim}
     * @param archiveNames given a version, the files to look for in that release, best first
     */
    static List<GitHubRelease> fetch(String repository, Function<String, List<String>> archiveNames)
            throws IOException, InterruptedException {
        URI uri = URI.create("https://api.github.com/repos/" + repository + "/releases?per_page=100");
        try (HttpClient client = client()) {
            HttpResponse<String> response = send(client,
                    HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofString());
            check(response);
            return parse(response.body(), repository, archiveNames);
        }
    }

    static List<GitHubRelease> parse(String json, String repository,
            Function<String, List<String>> archiveNames) throws IOException {
        String downloads = "https://github.com/" + repository + "/releases/download/";
        List<GitHubRelease> releases = new ArrayList<>();
        try {
            JsonArray items = JsonParser.parseString(json).getAsJsonArray();
            for (JsonElement item : items) {
                JsonObject release = item.getAsJsonObject();
                String version = release.get("tag_name").getAsString();
                // Not tags like "stable" and "nightly", which move from one build to another.
                if (!version.matches("v\\d{1,9}\\.\\d{1,9}\\.\\d{1,9}")) {
                    continue;
                }
                Map<String, JsonObject> assets = new HashMap<>();
                for (JsonElement asset : release.getAsJsonArray("assets")) {
                    assets.put(asset.getAsJsonObject().get("name").getAsString(),
                            asset.getAsJsonObject());
                }
                archiveNames.apply(version).stream().map(assets::get).filter(a -> a != null)
                        .findFirst()
                        .map(asset -> of(version, asset))
                        .filter(r -> r.archive.toString().startsWith(downloads))
                        .ifPresent(releases::add);
            }
        } catch (JsonParseException | IllegalStateException | NullPointerException
                | IllegalArgumentException | UnsupportedOperationException e) {
            throw new IOException("GitHub's list of releases isn't as expected", e);
        }
        releases.sort(Comparator.reverseOrder());
        return releases;
    }

    private static GitHubRelease of(String version, JsonObject asset) {
        JsonElement digest = asset.get("digest");
        String sha256 = digest != null && !digest.isJsonNull()
                && digest.getAsString().startsWith("sha256:")
                ? digest.getAsString().substring("sha256:".length()) : "";
        return new GitHubRelease(version,
                URI.create(asset.get("browser_download_url").getAsString()),
                asset.get("size").getAsLong(), sha256);
    }

    // ---- Installing ----

    interface Check {
        /** Throws if it doesn't work. */
        void run(Path executable) throws IOException, InterruptedException;
    }

    /**
     * Downloads and unpacks this release into a directory named after it, unless it's there
     * already. Can be interrupted.
     *
     * @param executable a file that should be in it, such as {@code bin/nvim}
     * @param check tries it out before it's moved into place
     * @param progress given how much has been downloaded, from 0 to 1
     */
    void install(Path directory, String executable, Check check, DoubleConsumer progress)
            throws IOException, InterruptedException {
        Path target = directory.resolve(version);
        if (Files.isExecutable(target.resolve(executable))) {
            return;
        }
        Files.createDirectories(directory);
        Path temp = Files.createTempDirectory(directory, "install-");
        try {
            Path file = temp.resolve(archive.getPath().substring(archive.getPath().lastIndexOf('/') + 1));
            download(file, progress);
            Path unpacked = Files.createDirectory(temp.resolve(version));
            // Windows 10 and later have tar too, and theirs also unpacks zip files.
            String systemRoot = System.getenv("SystemRoot");
            String tar = systemRoot != null ? systemRoot + "\\System32\\tar.exe" : "tar";
            NvimBinary.run(new ProcessBuilder(tar, "-xf", file.toString(),
                    "-C", unpacked.toString(), "--strip-components=1"));
            check.run(unpacked.resolve(executable));
            delete(target); // What's left of it, if it's there but doesn't work.
            Files.move(unpacked, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            delete(temp);
        }
    }

    private void download(Path file, DoubleConsumer progress)
            throws IOException, InterruptedException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e); // Every Java has it.
        }
        HttpClient client = client();
        try {
            HttpResponse<InputStream> response = send(client,
                    HttpRequest.newBuilder(archive).timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(file)) {
                check(response);
                byte[] buffer = new byte[1 << 16];
                long total = 0;
                for (int count; (count = in.read(buffer)) >= 0; ) {
                    if (Thread.interrupted()) {
                        throw new InterruptedIOException();
                    }
                    out.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    total += count;
                    progress.accept((double) total / size);
                }
                if (total != size) {
                    throw new IOException("The download was cut short");
                }
            }
        } finally {
            client.shutdownNow();
        }
        if (!sha256.isEmpty() && !sha256.equalsIgnoreCase(HexFormat.of().formatHex(digest.digest()))) {
            throw new IOException("The download is corrupt: its checksum is wrong");
        }
    }

    /** Deletes the versions in a directory other than those given. */
    static void prune(Path directory, Set<String> keep) throws IOException {
        try (var entries = Files.list(directory)) {
            for (Path entry : entries.toList()) {
                String name = entry.getFileName().toString();
                if (name.startsWith("v") && !keep.contains(name)) {
                    delete(entry);
                }
            }
        }
    }

    private static void delete(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                    throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                if (e != null) {
                    throw e;
                }
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static HttpClient client() {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20));
        new Proxies(System.getenv()).configure(builder);
        try {
            builder.sslContext(Certificates.context());
        } catch (GeneralSecurityException e) {
            // Then only Java's own certificates.
        }
        return builder.build();
    }

    private static <T> HttpResponse<T> send(HttpClient client, HttpRequest request,
            HttpResponse.BodyHandler<T> handler) throws IOException, InterruptedException {
        try {
            return client.send(request, handler);
        } catch (SSLHandshakeException e) {
            throw new IOException("Could not verify the certificate of " + request.uri().getHost()
                    + ". If a proxy or antivirus program inspects HTTPS, its certificate needs to be"
                    + " among the system's trusted root certificates. (" + e.getMessage() + ")", e);
        } catch (IOException e) {
            if (e.getCause() instanceof NullPointerException) {
                // A bug in Java, when a proxy for https keeps rejecting the password.
                throw new IOException("The proxy rejected the user name or password", e);
            }
            throw e;
        }
    }

    private static void check(HttpResponse<?> response) throws IOException {
        int status = response.statusCode();
        if (status == 407) {
            throw new IOException("The proxy needs a user name and password");
        }
        if (status == 403 || status == 429) {
            throw new IOException("GitHub is limiting requests from your address; try again later");
        }
        if (status != 200) {
            throw new IOException("GitHub answered with HTTP status " + status);
        }
    }
}
