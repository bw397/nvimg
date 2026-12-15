package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import javafx.scene.control.TreeItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileExplorerTest {
    @TempDir
    Path dir;

    private File root(String file) {
        return FileExplorer.rootFor(dir.resolve(file).toFile(), dir.resolve("home").toFile());
    }

    @Test
    void rootIsTheRepositoryElseHomeElseSlash() throws Exception {
        Files.createDirectories(dir.resolve("home/repo/.git"));
        Files.createDirectories(dir.resolve("home/repo/worktree"));
        Files.writeString(dir.resolve("home/repo/worktree/.git"), "gitdir: elsewhere");
        File home = dir.resolve("home").toFile();
        assertEquals(new File(home, "repo"), root("home/repo/not/yet/saved.txt"));
        assertEquals(new File(home, "repo"), root("home/repo"));
        assertEquals(new File(home, "repo"), root("home/repo/.git/COMMIT_EDITMSG"));
        assertEquals(new File(home, "repo/worktree"), root("home/repo/worktree/a.txt"));
        assertEquals(home, root("home/a.txt"));
        assertEquals(dir.getRoot().toFile(), root("homely/a.txt"));
    }

    @Test
    void homeMayBeASymlink() throws Exception {
        Path real = Files.createDirectories(dir.resolve("real")).toRealPath();
        Files.createSymbolicLink(dir.resolve("home"), real);
        assertEquals(real.toFile(), FileExplorer.rootFor(
                real.resolve("a.txt").toFile(), dir.resolve("home").toFile()));
    }

    private static List<String> names(FileItem item) {
        return item.getChildren().stream().map(TreeItem::getValue).map(File::getName).toList();
    }

    @Test
    void directoriesAreReadWhenExpandedAndRefreshed() throws Exception {
        Files.createDirectories(dir.resolve("z/inner"));
        Files.writeString(dir.resolve("B.txt"), "");
        Files.writeString(dir.resolve("a.txt"), "");
        FileItem item = new FileItem(dir.toFile(), child -> true);
        assertFalse(item.isLeaf());
        assertEquals(List.of(), names(item));
        item.setExpanded(true);
        assertEquals(List.of("z", "a.txt", "B.txt"), names(item));

        FileItem z = item.child(dir.resolve("z").toFile());
        z.setExpanded(true);
        Files.writeString(dir.resolve("z/new.txt"), "");
        Files.delete(dir.resolve("a.txt"));
        item.refresh();
        assertEquals(List.of("z", "B.txt"), names(item));
        assertEquals(z, item.getChildren().getFirst());
        assertTrue(z.isExpanded());
        assertEquals(List.of("inner", "new.txt"), names(z));
    }

    @Test
    void expandsAndCollapsesEverythingUnderADirectory() throws Exception {
        Files.createDirectories(dir.resolve("a/b/c"));
        Files.createDirectories(dir.resolve("a/.git/objects"));
        Files.createSymbolicLink(dir.resolve("a/b/loop"), dir);
        FileItem root = new FileItem(dir.toFile(), child -> true);
        root.setExpanded(true);
        FileItem a = root.child(dir.resolve("a").toFile());
        a.expandAll();
        FileItem b = a.child(dir.resolve("a/b").toFile());
        FileItem c = b.child(dir.resolve("a/b/c").toFile());
        assertTrue(a.isExpanded() && b.isExpanded() && c.isExpanded());
        assertFalse(a.child(dir.resolve("a/.git").toFile()).isExpanded());
        assertFalse(b.child(dir.resolve("a/b/loop").toFile()).isExpanded());

        root.collapseAll();
        assertTrue(root.isExpanded());
        assertFalse(a.isExpanded() || b.isExpanded() || c.isExpanded());
    }

    @Test
    void filterShowsMatchingFilesAndTheDirectoriesTheyAreIn() {
        File root = dir.toFile();
        List<File> files = List.of(new File(root, "a/b/Apple.txt"), new File(root, "a/pear.txt"),
                new File(root, "a/c/pineapple.txt"), new File(root, "plum.txt"),
                new File(root, "apples"), new File(root, "apples/fig.txt"));
        FileExplorer.Matches matches = FileExplorer.matching(root, files, "APPLE");
        assertEquals(Set.of(new File(root, "a"), new File(root, "a/b"), new File(root, "a/c"),
                        new File(root, "a/b/Apple.txt"), new File(root, "a/c/pineapple.txt"),
                        new File(root, "apples")),
                matches.shown());
        // A directory that matches is shown, but not opened unless something in it matches too.
        assertEquals(Set.of(new File(root, "a"), new File(root, "a/b"), new File(root, "a/c")),
                matches.opened());
        assertEquals(Set.of(), FileExplorer.matching(root, files, "kiwi").shown());
    }

    @Test
    void refreshingWithAFilterExpandsWhereItMatches() throws Exception {
        Files.createDirectories(dir.resolve("a/b"));
        Files.createDirectories(dir.resolve("c"));
        Files.writeString(dir.resolve("a/b/apple.txt"), "");
        Files.writeString(dir.resolve("a/b/pear.txt"), "");
        Files.writeString(dir.resolve("c/apple.txt"), "");
        File root = dir.toFile();
        AtomicReference<Set<File>> shown = new AtomicReference<>();
        FileItem item = new FileItem(root, child -> shown.get() == null
                || shown.get().contains(child.getValue()));
        item.setExpanded(true);
        assertEquals(List.of("a", "c"), names(item));

        FileExplorer.Matches matches = FileExplorer.matching(root,
                List.of(new File(root, "a/b/apple.txt"), new File(root, "a/b/pear.txt")), "apple");
        shown.set(matches.shown());
        item.refreshAll(child -> matches.opened().contains(child.getValue()));
        FileItem a = item.child(new File(root, "a"));
        FileItem b = a.child(new File(root, "a/b"));
        assertEquals(List.of("a"), names(item));
        assertTrue(a.isExpanded() && b.isExpanded());
        assertEquals(List.of("apple.txt"), names(b));
    }

    @Test
    void searchesDownToADepth() throws Exception {
        Files.createDirectories(dir.resolve("a/b/c"));
        Files.createDirectories(dir.resolve(".hidden"));
        Files.writeString(dir.resolve("a/b/c/deep.txt"), "");
        Files.writeString(dir.resolve(".hidden/x.txt"), "");
        Files.writeString(dir.resolve("a/.dot.txt"), "");
        Files.createSymbolicLink(dir.resolve("a/loop"), dir);
        File root = dir.toFile();
        assertEquals(Set.of(new File(root, "a")), Set.copyOf(FileExplorer.search(root, 1, true)));
        assertEquals(Set.of(new File(root, "a"), new File(root, "a/b"), new File(root, "a/loop")),
                Set.copyOf(FileExplorer.search(root, 2, true)));
        assertEquals(Set.of(new File(root, "a"), new File(root, "a/b"), new File(root, "a/loop"),
                        new File(root, "a/b/c"), new File(root, "a/b/c/deep.txt")),
                Set.copyOf(FileExplorer.search(root, 6, true)));
        assertEquals(Set.of(new File(root, "a"), new File(root, ".hidden"), new File(root, "a/b"),
                        new File(root, "a/loop"), new File(root, "a/.dot.txt"),
                        new File(root, ".hidden/x.txt")),
                Set.copyOf(FileExplorer.search(root, 2, false)));
    }
}
