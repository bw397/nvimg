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
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NvimReleaseTest {
    @TempDir
    Path dir;

    private static String release(String tag, String url, String digest) {
        return """
                {"tag_name": "%s", "assets": [
                  {"name": "other.zip", "size": 1, "browser_download_url": "x", "digest": null},
                  {"name": "nvim.tar.gz", "size": 5, "browser_download_url": "%s", "digest": %s}]}"""
                .formatted(tag, url, digest);
    }

    @Test
    void onlySuitableReleasesAreListedNewestFirst() throws Exception {
        String github = "https://github.com/neovim/neovim/releases/download/x/nvim.tar.gz";
        String json = "[" + String.join(",",
                release("v0.10.3", github, "null"),
                release("v0.10.4", github, "null"),
                release("v0.12.2", github, "\"sha256:abc\""),
                release("v0.12.10", github, "null"),
                release("v0.12.11", "https://example.com/nvim.tar.gz", "null"),
                release("v0.12.12/..", github, "null"),
                release("nightly", github, "null"),
                "{\"tag_name\": \"v0.13.0\", \"assets\": []}") + "]";
        List<GitHubRelease> releases = NvimRelease.parse(json, List.of("missing", "nvim.tar.gz"));
        assertEquals(List.of("v0.12.10", "v0.12.2", "v0.10.4"),
                releases.stream().map(GitHubRelease::version).toList());
        assertEquals("abc", releases.get(1).sha256());
        assertEquals("", releases.get(2).sha256());
        assertEquals(5, releases.get(2).size());
        assertEquals(List.of(), NvimRelease.parse(json, List.of()));
        assertThrows(IOException.class, () -> NvimRelease.parse("<html>", List.of()));
        assertThrows(IOException.class, () -> NvimRelease.parse("[{}]", List.of()));
    }

    @Test
    void archivesSuitTheSystem() {
        assertEquals("nvim-linux-x86_64.tar.gz", NvimRelease.archiveNames("Linux", "amd64").getFirst());
        assertEquals("nvim-linux-arm64.tar.gz", NvimRelease.archiveNames("Linux", "aarch64").getFirst());
        assertEquals("nvim-macos-arm64.tar.gz", NvimRelease.archiveNames("Mac OS X", "aarch64").getFirst());
        assertEquals("nvim-win64.zip", NvimRelease.archiveNames("Windows 11", "amd64").getFirst());
        assertEquals(List.of(), NvimRelease.archiveNames("Linux", "riscv64"));
    }

    @Test
    void oldVersionsAreNotSupported() {
        for (String old : List.of("v0.9.5", "v0.10.3", "v0.10.3-dev-5+gabc", "v0.10.0-dev")) {
            assertFalse(NvimRelease.isSupported(old), old);
        }
        for (String good : List.of("v0.10.4", "v0.11.0-dev", "v0.12.0-dev-12+g3a4", "v1.0.0")) {
            assertTrue(NvimRelease.isSupported(good), good);
        }
    }

    @Test
    void oldNvimIsRefused() throws Exception {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"));
        Path file = dir.resolve("nvim");
        NvimBinary nvim = new NvimBinary(file.toString(), false);
        Files.writeString(file, "#!/bin/sh\necho some warning >&2\necho NVIM v0.9.5\n");
        assertTrue(file.toFile().setExecutable(true));
        assertTrue(assertThrows(IOException.class, nvim::check).getMessage().contains("v0.9.5"));
        Files.writeString(file, "#!/bin/sh\necho some warning >&2\necho NVIM v0.11.0-dev-1+gabc\n");
        nvim.check();
        Files.writeString(file, "#!/bin/sh\necho something else\n");
        assertThrows(IOException.class, nvim::check);
    }

    /** An archive with a shell script in place of nvim. */
    private byte[] archive(String script) throws Exception {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"));
        Path bin = Files.createDirectories(dir.resolve("source/nvim-x/bin"));
        Path nvim = Files.writeString(bin.resolve("nvim"), "#!/bin/sh\n" + script + "\n");
        assertTrue(nvim.toFile().setExecutable(true));
        NvimBinary.run(new ProcessBuilder("tar", "-czf", dir.resolve("a.tar.gz").toString(),
                "-C", dir.resolve("source").toString(), "nvim-x"));
        return Files.readAllBytes(dir.resolve("a.tar.gz"));
    }

    private void install(String version, byte[] archive, String sha256) throws Exception {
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
            NvimRelease.install(new GitHubRelease(version, uri, archive.length, sha256),
                    dir.resolve("managed"), done -> { });
        } finally {
            server.stop(0);
        }
    }

    private List<String> managed() throws IOException {
        try (var files = Files.list(dir.resolve("managed"))) {
            return files.map(f -> f.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void installsAndPrunes() throws Exception {
        byte[] archive = archive("echo NVIM v0.11.0");
        String sha256 = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(archive));
        install("v0.11.0", archive, sha256);
        install("v0.12.0", archive, "");
        assertEquals(List.of("v0.11.0", "v0.12.0"), managed());
        assertEquals("v0.11.0", NvimBinary.managed(dir.resolve("managed"), "v0.11.0").version());

        GitHubRelease.prune(dir.resolve("managed"), Set.of("v0.12.0"));
        assertEquals(List.of("v0.12.0"), managed());
    }

    @Test
    void badDownloadsAreNotInstalled() throws Exception {
        byte[] good = archive("echo NVIM v0.11.0");
        assertTrue(assertThrows(IOException.class, () -> install("v0.11.0", good, "00"))
                .getMessage().contains("checksum"));
        byte[] broken = archive("echo no such library; exit 1");
        assertTrue(assertThrows(IOException.class, () -> install("v0.11.0", broken, ""))
                .getMessage().contains("no such library"));
        assertEquals(List.of(), managed());
        assertFalse(Files.exists(dir.resolve("managed/v0.11.0")));
    }
}
