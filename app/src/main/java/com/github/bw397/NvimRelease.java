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

/**
 * An official release of Neovim, built for this system.
 *
 * @param version such as {@code v0.12.0}
 * @param sha256 of the archive, or empty: GitHub has none for releases before mid-2025
 */
record NvimRelease(String version, URI archive, long size, String sha256)
        implements Comparable<NvimRelease> {
    private static final URI RELEASES =
            URI.create("https://api.github.com/repos/neovim/neovim/releases?per_page=100");
    private static final String DOWNLOADS = "https://github.com/neovim/neovim/releases/download/";
    /** The first that all of our tests pass with. */
    static final String OLDEST = "v0.10.4";
    private static final Comparator<String> BY_VERSION =
            (a, b) -> Arrays.compare(numbers(a), numbers(b));

    private static int[] numbers(String version) {
        return Arrays.stream(version.substring(1).split("\\.")).mapToInt(Integer::parseInt).toArray();
    }

    static int compare(String version, String other) {
        return BY_VERSION.compare(version, other);
    }

    /** Whether we can use a version, which may be a development one like {@code v0.12.0-dev-12+g3a4}. */
    static boolean isSupported(String version) {
        return compare(version.replaceFirst("[-+].*", ""), OLDEST) >= 0;
    }

    @Override
    public int compareTo(NvimRelease other) {
        return compare(version, other.version);
    }

    // ---- Listing ----

    /** Asks GitHub for the releases that can be installed, newest first. */
    static List<NvimRelease> fetch() throws IOException, InterruptedException {
        try (HttpClient client = client()) {
            HttpResponse<String> response = send(client,
                    HttpRequest.newBuilder(RELEASES).timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofString());
            check(response);
            return parse(response.body(),
                    archiveNames(System.getProperty("os.name"), System.getProperty("os.arch")));
        }
    }

    /** @param archiveNames the files to look for in each release, best first */
    static List<NvimRelease> parse(String json, List<String> archiveNames) throws IOException {
        List<NvimRelease> releases = new ArrayList<>();
        try {
            JsonArray items = JsonParser.parseString(json).getAsJsonArray();
            for (JsonElement item : items) {
                JsonObject release = item.getAsJsonObject();
                String version = release.get("tag_name").getAsString();
                // Not the "stable" and "nightly" tags, which move from one build to another.
                if (!version.matches("v\\d{1,9}\\.\\d{1,9}\\.\\d{1,9}")
                        || compare(version, OLDEST) < 0) {
                    continue;
                }
                Map<String, JsonObject> assets = new HashMap<>();
                for (JsonElement asset : release.getAsJsonArray("assets")) {
                    assets.put(asset.getAsJsonObject().get("name").getAsString(),
                            asset.getAsJsonObject());
                }
                archiveNames.stream().map(assets::get).filter(a -> a != null).findFirst()
                        .map(asset -> of(version, asset))
                        .filter(r -> r.archive.toString().startsWith(DOWNLOADS))
                        .ifPresent(releases::add);
            }
        } catch (JsonParseException | IllegalStateException | NullPointerException
                | IllegalArgumentException | UnsupportedOperationException e) {
            throw new IOException("GitHub's list of releases isn't as expected", e);
        }
        releases.sort(Comparator.reverseOrder());
        return releases;
    }

    private static NvimRelease of(String version, JsonObject asset) {
        JsonElement digest = asset.get("digest");
        String sha256 = digest != null && !digest.isJsonNull()
                && digest.getAsString().startsWith("sha256:")
                ? digest.getAsString().substring("sha256:".length()) : "";
        return new NvimRelease(version,
                URI.create(asset.get("browser_download_url").getAsString()),
                asset.get("size").getAsLong(), sha256);
    }

    /** What the archives for a system may be called, best first; empty if there aren't any. */
    static List<String> archiveNames(String osName, String osArch) {
        String os = osName.toLowerCase();
        boolean arm = List.of("aarch64", "arm64").contains(osArch);
        if (!arm && !List.of("amd64", "x86_64").contains(osArch)) {
            return List.of();
        }
        if (os.contains("windows")) {
            // Windows on ARM can run the other kind too.
            return arm ? List.of("nvim-win-arm64.zip", "nvim-win64.zip") : List.of("nvim-win64.zip");
        }
        if (os.contains("mac")) {
            return List.of(arm ? "nvim-macos-arm64.tar.gz" : "nvim-macos-x86_64.tar.gz");
        }
        if (os.contains("linux")) {
            // The last is what it was called before 0.10.4.
            return arm ? List.of("nvim-linux-arm64.tar.gz")
                    : List.of("nvim-linux-x86_64.tar.gz", "nvim-linux64.tar.gz");
        }
        return List.of();
    }

    // ---- Installing ----

    /**
     * Downloads and unpacks this release into a directory named after it, unless it's there
     * already. Can be interrupted.
     *
     * @param progress given how much has been downloaded, from 0 to 1
     */
    void install(Path directory, DoubleConsumer progress) throws IOException, InterruptedException {
        Path target = directory.resolve(version);
        if (Files.isExecutable(Path.of(NvimBinary.managed(directory, version).command()))) {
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
            try {
                NvimBinary.managed(temp, version).version();
            } catch (IOException e) {
                throw new IOException("Neovim " + version + " doesn't work on this system: "
                        + e.getMessage(), e);
            }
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
        return builder.build();
    }

    private static <T> HttpResponse<T> send(HttpClient client, HttpRequest request,
            HttpResponse.BodyHandler<T> handler) throws IOException, InterruptedException {
        try {
            return client.send(request, handler);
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
