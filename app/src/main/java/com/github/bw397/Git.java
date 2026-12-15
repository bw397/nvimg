package com.github.bw397;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Asks Git about the files in a repository. Each blocks while Git looks. */
final class Git {
    private static final String IGNORED = "!! ";

    private Git() {}

    /**
     * The files and directories that a repository ignores, but not what's in those directories.
     *
     * @throws IOException if Git isn't installed, or fails
     */
    static Set<File> ignored(File repository) throws IOException, InterruptedException {
        // Without --untracked-files=all, it leaves out ignored files that are in untracked directories.
        return Stream.of(run(repository, "status", "--porcelain", "-z", "--ignored=matching",
                        "--untracked-files=all", "--ignore-submodules=all", "--no-renames"))
                .filter(line -> line.startsWith(IGNORED))
                .map(line -> new File(repository, line.substring(IGNORED.length())))
                .collect(Collectors.toSet());
    }

    /**
     * The files in a repository's index. A submodule is there as a single entry, its directory.
     *
     * @throws IOException if Git isn't installed, or fails
     */
    static List<File> tracked(File repository) throws IOException, InterruptedException {
        return Stream.of(run(repository, "ls-files", "-z", "--cached"))
                .map(line -> new File(repository, line))
                .toList();
    }

    /** Git's output, split where it puts a NUL. */
    private static String[] run(File repository, String... args)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git", "-C", repository.getPath()));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("GIT_OPTIONAL_LOCKS", "0"); // Don't get in the way of other Gits.
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = builder.start();
        String output;
        try (var in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (process.waitFor() != 0) {
            throw new IOException("git " + args[0] + " failed");
        }
        return output.isEmpty() ? new String[0] : output.split("\0");
    }
}
