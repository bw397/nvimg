package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
    void filterHidesFilesButNotDirectories() throws Exception {
        Files.createDirectories(dir.resolve("inner"));
        Files.writeString(dir.resolve("inner/Apple.txt"), "");
        Files.writeString(dir.resolve("inner/pear.txt"), "");
        Files.writeString(dir.resolve("pineapple.txt"), "");
        Files.writeString(dir.resolve("plum.txt"), "");
        String[] text = {"APPLE"};
        FileItem item = new FileItem(dir.toFile(), child -> !child.isLeaf()
                || FileExplorer.matches(child.getValue(), text[0]));
        item.setExpanded(true);
        assertEquals(List.of("inner", "pineapple.txt"), names(item));
        FileItem inner = (FileItem) item.getChildren().getFirst();
        inner.setExpanded(true);
        assertEquals(List.of("Apple.txt"), names(inner));

        text[0] = "";
        item.refresh();
        assertEquals(List.of("inner", "pineapple.txt", "plum.txt"), names(item));
        assertEquals(List.of("Apple.txt", "pear.txt"), names(inner));
    }
}
