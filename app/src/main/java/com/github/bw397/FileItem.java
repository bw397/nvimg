package com.github.bw397;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.scene.control.TreeItem;

/** A file or directory in the {@link FileExplorer}. A directory is read when it is expanded. */
final class FileItem extends TreeItem<File> {
    private static final Comparator<FileItem> DIRECTORIES_FIRST =
            Comparator.comparing((FileItem item) -> !item.directory)
                    .thenComparing(item -> item.getValue().getName(), String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(TreeItem::getValue);

    /** Enough for most projects, but not so many (as in a home directory) that the GUI hangs. */
    private static final int MAX_EXPANDED = 2000;

    private final boolean directory;
    /** Which to show of what's in a directory. */
    private final Predicate<FileItem> filter;
    /** Whether it's only collapsed for the moment. */
    private boolean outOfSight;

    /** @param filter may change what it accepts, which shows on the next refresh */
    FileItem(File file, Predicate<FileItem> filter) {
        super(file);
        this.filter = filter;
        directory = file.isDirectory();
        expandedProperty().addListener((obs, old, expanded) -> {
            if (!outOfSight) {
                refresh();
            }
        });
    }

    @Override
    public boolean isLeaf() {
        return !directory;
    }

    /** The item for a file in this directory, or null. */
    FileItem child(File file) {
        for (TreeItem<File> child : getChildren()) {
            if (child.getValue().equals(file)) {
                return (FileItem) child;
            }
        }
        return null;
    }

    /**
     * Expands this directory and those under it, nearest first, up to a limit. Those that are symlinks
     * are left out, as they may be endless, and so are Git's own.
     */
    void expandAll() {
        outOfSight(() -> expandEach(item -> !item.getValue().getName().equals(".git")
                && !Files.isSymbolicLink(item.getValue().toPath())));
    }

    /** Rereads it all, and expands the directories under it that {@code expand} accepts. */
    private void expandEach(Predicate<FileItem> expand) {
        reload();
        Deque<FileItem> pending = new ArrayDeque<>();
        pending.add(this);
        for (int count = 0; !pending.isEmpty() && count < MAX_EXPANDED; count++) {
            FileItem item = pending.remove();
            if (item != this) {
                item.setExpanded(true);
            }
            for (TreeItem<File> child : item.getChildren()) {
                if (!child.isLeaf() && expand.test((FileItem) child)) {
                    pending.add((FileItem) child);
                }
            }
        }
    }

    /**
     * Refreshes, when much of it may change, and expands the directories under it that {@code expand}
     * accepts, such as those with files that match a filter.
     */
    void refreshAll(Predicate<FileItem> expand) {
        if (isExpanded()) {
            outOfSight(() -> expandEach(expand));
        }
    }

    /**
     * Collapses this directory while something is done to it, and leaves it expanded. Otherwise, for
     * every change, the tree counts all the rows on show, which can take seconds in all.
     */
    private void outOfSight(Runnable work) {
        outOfSight = true;
        setExpanded(false);
        work.run();
        setExpanded(true);
        outOfSight = false;
    }

    /** Collapses this directory and those under it, except that the root itself stays open. */
    void collapseAll() {
        // This one first, so that the rest are out of sight.
        if (getParent() != null) {
            setExpanded(false);
        }
        for (TreeItem<File> child : getChildren()) {
            ((FileItem) child).collapseAll();
        }
    }

    /** Rereads this directory and those in it, where expanded, keeping what hasn't changed. */
    void refresh() {
        if (isExpanded()) {
            reload();
        }
    }

    private void reload() {
        Map<File, FileItem> existing = getChildren().stream()
                .collect(Collectors.toMap(TreeItem::getValue, child -> (FileItem) child));
        File[] files = getValue().listFiles(); // Null if it can't be read.
        List<FileItem> children = Stream.of(files == null ? new File[0] : files)
                .map(file -> new FileItem(file, filter))
                .filter(filter)
                .map(item -> {
                    FileItem old = existing.get(item.getValue());
                    return old != null && old.directory == item.directory ? old : item;
                })
                .sorted(DIRECTORIES_FIRST)
                .toList();
        if (!getChildren().equals(children)) {
            getChildren().setAll(children);
        }
        children.forEach(FileItem::refresh);
    }
}
