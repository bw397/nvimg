package com.github.bw397;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.DoubleConsumer;

/** Neovim's official releases. */
final class NvimRelease {
    private static final String REPOSITORY = "neovim/neovim";
    /** The first that all of our tests pass with. */
    static final String OLDEST = "v0.10.4";

    private NvimRelease() {}

    /** Whether we can use a version, which may be a development one like {@code v0.12.0-dev-12+g3a4}. */
    static boolean isSupported(String version) {
        return GitHubRelease.compare(version.replaceFirst("[-+].*", ""), OLDEST) >= 0;
    }

    /** Asks GitHub for the releases that can be installed, newest first. */
    static List<GitHubRelease> fetch() throws IOException, InterruptedException {
        List<String> names =
                archiveNames(System.getProperty("os.name"), System.getProperty("os.arch"));
        return supported(GitHubRelease.fetch(REPOSITORY, version -> names));
    }

    /** @param archiveNames the files to look for in each release, best first */
    static List<GitHubRelease> parse(String json, List<String> archiveNames) throws IOException {
        return supported(GitHubRelease.parse(json, REPOSITORY, version -> archiveNames));
    }

    private static List<GitHubRelease> supported(List<GitHubRelease> releases) {
        return releases.stream().filter(r -> isSupported(r.version())).toList();
    }

    /** Installs a release as a managed nvim. Can be interrupted. */
    static void install(GitHubRelease release, Path directory, DoubleConsumer progress)
            throws IOException, InterruptedException {
        Path installed = directory.resolve(release.version());
        Path nvim = Path.of(NvimBinary.managed(directory, release.version()).command());
        release.install(directory, installed.relativize(nvim).toString(), executable -> {
            try {
                new NvimBinary(executable.toString(), true).version();
            } catch (IOException e) {
                throw new IOException("Neovim " + release.version()
                        + " doesn't work on this system: " + e.getMessage(), e);
            }
        }, progress);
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
}
