package com.github.bw397;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Finds which files Git ignores. */
final class GitIgnore {
    private static final String IGNORED = "!! ";

    private GitIgnore() {}

    /**
     * The files and directories that a repository ignores, but not what's in those directories. Blocks
     * while Git looks for them.
     *
     * @throws IOException if Git isn't installed, or fails
     */
    static Set<File> list(File repository) throws IOException, InterruptedException {
        // Without --untracked-files=all, it leaves out ignored files that are in untracked directories.
        ProcessBuilder builder = new ProcessBuilder(List.of("git", "-C", repository.getPath(),
                "status", "--porcelain", "-z", "--ignored=matching", "--untracked-files=all",
                "--ignore-submodules=all", "--no-renames"));
        builder.environment().put("GIT_OPTIONAL_LOCKS", "0"); // Don't get in the way of other Gits.
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = builder.start();
        String output;
        try (var in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (process.waitFor() != 0) {
            throw new IOException("git status failed");
        }
        return Stream.of(output.split("\0"))
                .filter(line -> line.startsWith(IGNORED))
                .map(line -> new File(repository, line.substring(IGNORED.length())))
                .collect(Collectors.toSet());
    }
}
