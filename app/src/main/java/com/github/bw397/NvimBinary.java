package com.github.bw397;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An nvim to run: either the system's or a managed one, which is one that nvimg has installed.
 *
 * @param command a path, or a name to look for on the PATH
 */
record NvimBinary(String command, boolean managed) {
    static final NvimBinary SYSTEM = new NvimBinary("nvim", false);

    private static final boolean WINDOWS =
            System.getProperty("os.name").toLowerCase().contains("windows");
    private static final Preferences PREFS = Preferences.userNodeForPackage(NvimBinary.class);
    private static final Pattern VERSION =
            Pattern.compile("^NVIM (v\\d{1,9}\\.\\d{1,9}\\.\\d{1,9}\\S*)");
    private static final String USE_MANAGED = "useManagedNvim";
    private static final String MANAGED_VERSION = "managedNvimVersion";

    /** The one the user has chosen. It might not exist. */
    static NvimBinary chosen() {
        return useManaged() ? managed(directory(), managedVersion()) : SYSTEM;
    }

    static NvimBinary managed(Path directory, String version) {
        Path file = directory.resolve(version).resolve("bin").resolve(WINDOWS ? "nvim.exe" : "nvim");
        return new NvimBinary(file.toString(), true);
    }

    static boolean useManaged() {
        return PREFS.getBoolean(USE_MANAGED, false);
    }

    static void setUseManaged(boolean value) {
        PREFS.putBoolean(USE_MANAGED, value);
        flush();
    }

    /** Such as {@code v0.12.0}, or empty if there's no managed nvim. */
    static Optional<String> installedVersion() {
        String version = managedVersion();
        return !version.isEmpty()
                && Files.isExecutable(Path.of(managed(directory(), version).command()))
                ? Optional.of(version) : Optional.empty();
    }

    static void setInstalledVersion(String version) {
        PREFS.put(MANAGED_VERSION, version);
        flush();
    }

    private static String managedVersion() {
        return PREFS.get(MANAGED_VERSION, "");
    }

    private static void flush() {
        try {
            PREFS.flush();
        } catch (BackingStoreException e) {
            System.err.println("nvimg: could not save which Neovim to use: " + e.getMessage());
        }
    }

    /** Where managed versions are kept, each in a directory named after it. */
    static Path directory() {
        String home = System.getProperty("user.home");
        if (WINDOWS) {
            String local = System.getenv("LOCALAPPDATA");
            return (local != null ? Path.of(local) : Path.of(home, "AppData", "Local"))
                    .resolve("nvimg").resolve("neovim");
        }
        if (System.getProperty("os.name").toLowerCase().contains("mac")) {
            return Path.of(home, "Library", "Application Support", "nvimg", "neovim");
        }
        String data = System.getenv("XDG_DATA_HOME");
        return (data != null && data.startsWith("/") ? Path.of(data) : Path.of(home, ".local", "share"))
                .resolve("nvimg").resolve("neovim");
    }

    /** Where the system's nvim is, if it has one. */
    static Optional<Path> findOnPath() {
        String path = System.getenv("PATH");
        for (String entry : (path == null ? "" : path).split(File.pathSeparator)) {
            try {
                Path file = Path.of(entry).resolve(WINDOWS ? "nvim.exe" : "nvim");
                if (!entry.isEmpty() && Files.isRegularFile(file) && Files.isExecutable(file)) {
                    return Optional.of(file);
                }
            } catch (InvalidPathException e) {
                // Not a directory, then.
            }
        }
        return Optional.empty();
    }

    ProcessBuilder process(List<String> args) {
        List<String> line = new ArrayList<>(List.of(command));
        line.addAll(args);
        ProcessBuilder builder = new ProcessBuilder(line);
        if (managed) {
            // Set if we've been started from another nvim's terminal, whose files aren't for us.
            builder.environment().remove("VIM");
            builder.environment().remove("VIMRUNTIME");
        }
        return builder;
    }

    /** Runs it to find its version, such as {@code v0.12.0}. Throws if it doesn't work. */
    String version() throws IOException, InterruptedException {
        String output = run(process(List.of("--version")));
        // Not necessarily the first line, as there may be warnings.
        return output.lines().map(VERSION::matcher).filter(Matcher::find).findFirst()
                .map(m -> m.group(1))
                .orElseThrow(() -> new IOException(
                        "Unexpected output from nvim --version: " + output.strip()));
    }

    /** Throws if it doesn't work or is too old for us. Waits for it, but only to print its version. */
    void check() throws IOException {
        try {
            String version = version();
            if (!NvimRelease.isSupported(version)) {
                throw new IOException("it is " + version + ", but nvimg needs "
                        + NvimRelease.OLDEST + " or later.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
    }

    /** Runs something to completion and returns its output. Throws if it fails. */
    static String run(ProcessBuilder builder) throws IOException, InterruptedException {
        Process process = builder.redirectErrorStream(true).start();
        try {
            process.getOutputStream().close();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(1, TimeUnit.MINUTES) || process.exitValue() != 0) {
                throw new IOException(output.isBlank()
                        ? builder.command().getFirst() + " failed" : output.strip());
            }
            return output;
        } finally {
            process.destroy();
        }
    }
}
