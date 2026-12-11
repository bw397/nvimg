package com.github.bw397;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.DoubleConsumer;

/**
 * Installs other versions of nvimg itself. Each has its own directory, beside a file called
 * {@code current} that names the one to use, and then the version of the original: the nvimg that the
 * user installed by hand. The original's start script (see update.sh and update.bat) runs the other
 * instead, unless it's since been replaced by another version by hand.
 */
final class Updates {
    static final String REPOSITORY = "bw397/nvimg";
    /** An argument that has nvimg only print its version. Every later release must support it. */
    static final String PRINT_VERSION = "--nvimg-version";

    private static final boolean WINDOWS =
            System.getProperty("os.name").toLowerCase().contains("windows");
    private static final String CURRENT = "current";
    /** The first that can be installed by another, and so from which it's possible to change again. */
    static final String OLDEST = "v0.1.5";

    private Updates() {}

    /** The version that's running, such as {@code v0.2.0}. */
    static String running() {
        return "v" + AboutDialog.version();
    }

    /** The version that the user installed by hand. */
    static String original() {
        return isOriginal() ? running() : read(directory()).map(Current::original).orElse(running());
    }

    private static boolean isOriginal() {
        try {
            Path jar = Path.of(Updates.class.getProtectionDomain().getCodeSource().getLocation()
                    .toURI()).toRealPath();
            return !Files.exists(directory()) || !jar.startsWith(directory().toRealPath());
        } catch (IOException | URISyntaxException e) {
            return true;
        }
    }

    /** The version that will run next time. */
    static String next() {
        return installed().orElse(original());
    }

    /** The version to run in place of the original, if there's one. */
    static Optional<String> installed() {
        return installed(directory(), original());
    }

    static Optional<String> installed(Path directory, String original) {
        return read(directory)
                .filter(c -> c.original.equals(original) && !c.version.equals(original))
                .map(Current::version)
                .filter(v -> Files.isExecutable(directory.resolve(v).resolve(script())));
    }

    /** What's in the file of that name. */
    private record Current(String version, String original) {}

    private static Optional<Current> read(Path directory) {
        try {
            String[] versions = Files.readString(directory.resolve(CURRENT)).strip().split(" ");
            return versions.length == 2
                    ? Optional.of(new Current("v" + versions[0], "v" + versions[1]))
                    : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static void write(Path directory, String version, String original) throws IOException {
        Files.createDirectories(directory);
        Path file = Files.writeString(Files.createTempFile(directory, CURRENT, ""),
                version.substring(1) + " " + original.substring(1) + System.lineSeparator());
        Files.move(file, directory.resolve(CURRENT), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    /** Asks GitHub for the releases that can be installed, newest first. */
    static List<GitHubRelease> fetch() throws IOException, InterruptedException {
        Optional<String> platform =
                platform(System.getProperty("os.name"), System.getProperty("os.arch"));
        return GitHubRelease.fetch(REPOSITORY, version -> platform.map(p ->
                        "nvimg-" + version.substring(1) + "-" + p + (WINDOWS ? ".zip" : ".tar.gz"))
                .stream().toList()).stream()
                .filter(r -> GitHubRelease.compare(r.version(), OLDEST) >= 0).toList();
    }

    /** What the build calls a system, or empty if there are no releases for it. */
    static Optional<String> platform(String osName, String osArch) {
        String os = osName.toLowerCase();
        boolean arm = List.of("aarch64", "arm64").contains(osArch);
        if (!arm && !List.of("amd64", "x86_64").contains(osArch)) {
            return Optional.empty();
        }
        String arch = arm ? "aarch_64" : "x86_64";
        return os.contains("windows") ? Optional.of("windows-" + arch).filter(p -> !arm)
                : os.contains("mac") ? Optional.of("osx-" + arch)
                : os.contains("linux") ? Optional.of("linux-" + arch) : Optional.empty();
    }

    /** Goes back to the original, from the next time nvimg starts. */
    static void revert() throws IOException {
        // Rather than delete the file, as it's how any other version knows what the original is.
        write(directory(), original(), original());
    }

    /** Installs a release for the next time nvimg starts. Can be interrupted. */
    static void install(GitHubRelease release, DoubleConsumer progress)
            throws IOException, InterruptedException {
        if (release.version().equals(original())) {
            revert(); // As it's here already.
        } else {
            install(release, directory(), original(), progress);
        }
    }

    static void install(GitHubRelease release, Path directory, String original,
            DoubleConsumer progress) throws IOException, InterruptedException {
        if (release.sha256().isEmpty()) {
            throw new IOException("GitHub has no checksum for it");
        }
        Optional<String> previous = read(directory).map(Current::version);
        release.install(directory, script(), script -> {
            String output;
            try {
                output = NvimBinary.run(new ProcessBuilder(script.toString(), PRINT_VERSION));
            } catch (IOException e) {
                // Such as if it needs a newer Java.
                throw new IOException("nvimg " + release.version() + " doesn't work on this system: "
                        + e.getMessage(), e);
            }
            if (output.lines().noneMatch(release.version()::equals)) {
                throw new IOException("It isn't nvimg " + release.version() + ": " + output.strip());
            }
        }, progress);

        write(directory, release.version(), original);

        // Leave those that may still be running.
        Set<String> keep = new HashSet<>(Set.of(release.version(), running()));
        previous.ifPresent(keep::add);
        try {
            GitHubRelease.prune(directory, keep);
        } catch (IOException e) {
            System.err.println("nvimg: could not delete an old version: " + e);
        }
    }

    private static String script() {
        return Path.of("bin", WINDOWS ? "nvimg.bat" : "nvimg").toString();
    }

    /** The start scripts look here too. */
    static Path directory() {
        return NvimBinary.directory().resolveSibling("app");
    }
}
