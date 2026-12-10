package com.github.bw397;

import java.io.File;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.scene.control.TreeItem;

/** A file or directory in the {@link FileExplorer}. A directory is read when it is expanded. */
final class FileItem extends TreeItem<File> {
    private static final Comparator<FileItem> DIRECTORIES_FIRST =
            Comparator.comparing((FileItem item) -> !item.directory)
                    .thenComparing(item -> item.getValue().getName(), String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(TreeItem::getValue);

    private final boolean directory;

    FileItem(File file) {
        super(file);
        directory = file.isDirectory();
        expandedProperty().addListener((obs, old, expanded) -> refresh());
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

    /** Rereads this directory and those in it, where expanded, keeping what hasn't changed. */
    void refresh() {
        if (!isExpanded()) {
            return;
        }
        Map<File, FileItem> existing = getChildren().stream()
                .collect(Collectors.toMap(TreeItem::getValue, child -> (FileItem) child));
        File[] files = getValue().listFiles(); // Null if it can't be read.
        List<FileItem> children = Stream.of(files == null ? new File[0] : files)
                .map(FileItem::new)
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
