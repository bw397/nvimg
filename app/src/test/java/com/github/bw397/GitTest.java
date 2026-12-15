package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitTest {
    @TempDir
    Path dir;

    private void git(String... args) throws Exception {
        String[] command = new String[args.length + 3];
        command[0] = "git";
        command[1] = "-C";
        command[2] = dir.toString();
        System.arraycopy(args, 0, command, 3, args.length);
        assertEquals(0, new ProcessBuilder(command).inheritIO().start().waitFor());
    }

    private void write(String file) throws IOException {
        Path path = dir.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, "");
    }

    @Test
    void listsIgnoredFilesAndDirectories() throws Exception {
        git("init", "-q");
        Files.writeString(dir.resolve(".gitignore"), "build\n*.log\n");
        write("build/out/a.txt");
        write("src/a.txt");
        write("src/caf\u00e9 1.log");
        write("only/b.log");
        write("tracked.log");
        git("add", "-f", "tracked.log");
        File root = dir.toFile();
        assertEquals(
                Set.of(new File(root, "build"), new File(root, "src/caf\u00e9 1.log"),
                        new File(root, "only/b.log")),
                Git.ignored(root));
    }

    @Test
    void listsTheIndex() throws Exception {
        git("init", "-q");
        write("src/caf\u00e9 1.txt");
        write("staged.txt");
        write("untracked.txt");
        git("add", "src", "staged.txt");
        File root = dir.toFile();
        assertEquals(List.of(new File(root, "src/caf\u00e9 1.txt"), new File(root, "staged.txt")),
                Git.tracked(root));
    }

    @Test
    void anEmptyIndexHasNothing() throws Exception {
        git("init", "-q");
        assertEquals(List.of(), Git.tracked(dir.toFile()));
    }

    @Test
    void failsOutsideARepository() {
        assertThrows(IOException.class, () -> Git.ignored(dir.toFile()));
        assertThrows(IOException.class, () -> Git.tracked(dir.toFile()));
    }
}
