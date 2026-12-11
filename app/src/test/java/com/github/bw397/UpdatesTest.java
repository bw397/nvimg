package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UpdatesTest {
    @TempDir
    Path dir;

    @BeforeEach
    void notOnWindows() {
        assumeFalse(System.getProperty("os.name").startsWith("Windows")); // These run shell scripts.
    }

    @Test
    void platformsAreThoseReleased() {
        assertEquals(Optional.of("linux-x86_64"), Updates.platform("Linux", "amd64"));
        assertEquals(Optional.of("osx-aarch_64"), Updates.platform("Mac OS X", "aarch64"));
        assertEquals(Optional.of("windows-x86_64"), Updates.platform("Windows 11", "amd64"));
        assertEquals(Optional.empty(), Updates.platform("Windows 11", "aarch64"));
        assertEquals(Optional.empty(), Updates.platform("Linux", "riscv64"));
    }

    private Path script(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "#!/bin/sh\n" + text + "\n");
        assertTrue(file.toFile().setExecutable(true));
        return file;
    }

    /** Installs a version whose start script does as given. */
    private void install(String version, String text) throws Exception {
        script(dir.resolve("source/nvimg-x/bin/nvimg"), text);
        Path file = dir.resolve("a.tar.gz");
        NvimBinary.run(new ProcessBuilder("tar", "-czf", file.toString(),
                "-C", dir.resolve("source").toString(), "nvimg-x"));
        byte[] archive = Files.readAllBytes(file);
        HttpServer server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, archive.length);
            exchange.getResponseBody().write(archive);
            exchange.close();
        });
        server.start();
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/a.tar.gz");
            String sha256 = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(archive));
            Updates.install(new GitHubRelease(version, uri, archive.length, sha256),
                    dir.resolve("app"), "v98.0.0", done -> { });
        } finally {
            server.stop(0);
        }
    }

    private Optional<String> installed() {
        return Updates.installed(dir.resolve("app"), "v98.0.0");
    }

    @Test
    void installsTheNewVersionAndKeepsTheLast() throws Exception {
        assertEquals(Optional.empty(), installed());
        for (int i = 1; i <= 3; i++) {
            install("v99.0." + i, "[ \"$1\" = --nvimg-version ] && echo v99.0." + i);
            assertEquals(Optional.of("v99.0." + i), installed());
        }
        install("v97.0.0", "echo v97.0.0"); // Going back works too.
        assertEquals(Optional.of("v97.0.0"), installed());
        // As if the original had been replaced by hand.
        assertEquals(Optional.empty(), Updates.installed(dir.resolve("app"), "v98.0.1"));
        try (var files = Files.list(dir.resolve("app"))) {
            assertEquals(List.of("current", "v97.0.0", "v99.0.3"),
                    files.map(f -> f.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void versionsThatDoNotWorkAreNotInstalled() throws Exception {
        install("v99.0.1", "echo v99.0.1");
        for (String broken : List.of("echo needs a newer Java; exit 1", "echo v98.0.0")) {
            assertThrows(IOException.class, () -> install("v99.0.2", broken));
        }
        assertThrows(IOException.class, () -> Updates.install(
                new GitHubRelease("v99.0.2", URI.create("http://localhost:1/"), 1, ""),
                dir.resolve("app"), "v98.0.0", done -> { }));
        assertEquals(Optional.of("v99.0.1"), installed());
        assertFalse(Files.exists(dir.resolve("app/v99.0.2")));
    }

    /** What runs when version 1.2.3 is started. */
    private String run(String... args) throws Exception {
        String update = Files.readString(Path.of("src/scripts/update.sh"))
                .replace("__VERSION__", "1.2.3");
        Path script = script(dir.resolve("home/bin/nvimg"),
                "APP_HOME='" + dir.resolve("home") + "'\n" + update + "\necho original \"$@\"");
        ProcessBuilder builder = new ProcessBuilder(script.toString());
        builder.command().addAll(List.of(args));
        builder.environment().put("HOME", dir.toString());
        builder.environment().put("XDG_DATA_HOME", dir.resolve("my data").toString());
        return NvimBinary.run(builder).strip();
    }

    @Test
    void startScriptRunsTheInstalledVersion() throws Exception {
        boolean mac = System.getProperty("os.name").startsWith("Mac");
        Path app = dir.resolve(mac ? "Library/Application Support/nvimg/app" : "my data/nvimg/app");
        Files.createDirectories(app);
        assertEquals("original", run());
        for (String version : List.of("2.0.0", "1.0.0", "1.2.3")) {
            script(app.resolve("v" + version + "/bin/nvimg"), "echo " + version + " \"$@\"");
        }
        Files.writeString(app.resolve("current"), "2.0.0 1.2.3\n");
        assertEquals("2.0.0 a b  c", run("a", "b  c"));
        Files.writeString(app.resolve("current"), "1.0.0 1.2.3\n");
        assertEquals("1.0.0", run());
        // The original has been replaced by hand, it's the original, it's missing, or it's damaged.
        for (String other : List.of("2.0.0 1.2.2", "1.2.3 1.2.3", "3.0.0 1.2.3", "2.0.0", "")) {
            Files.writeString(app.resolve("current"), other + "\n");
            assertEquals("original", run(), other);
        }
    }
}
