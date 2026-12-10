package com.github.bw397;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.value.ObservableDoubleValue;
import javafx.scene.Cursor;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Region;

/**
 * A tree of files, with a right-hand edge that can be dragged. What's selected is always nvim's
 * current file: clicks don't select, they only open files and expand directories.
 */
final class FileExplorer extends BorderPane {
    private static final double DEFAULT_WIDTH = 220;
    /** Always leave at least this much of the window for nvim. */
    private static final double MIN_REMAINING = 200;

    private final TreeView<File> tree = new TreeView<>();
    private final DoubleProperty width = new SimpleDoubleProperty(DEFAULT_WIDTH);
    private final ObservableDoubleValue windowWidth;
    private final Consumer<File> onOpen;
    /** Kept so that going back to a root finds the same directories expanded. */
    private final Map<File, FileItem> roots = new HashMap<>();
    /** Null if it isn't a file, such as help or a new tab. */
    private File current;

    FileExplorer(ObservableDoubleValue windowWidth, Consumer<File> onOpen) {
        this.windowWidth = windowWidth;
        this.onOpen = onOpen;
        getStyleClass().add("file-explorer");
        tree.setFocusTraversable(false);
        tree.setMinWidth(0);
        tree.prefWidthProperty().bind(Bindings.createDoubleBinding(
                () -> limit(width.get()), width, windowWidth));
        tree.setCellFactory(view -> new FileCell());

        Region edge = new Region();
        edge.getStyleClass().add("edge");
        edge.setCursor(Cursor.H_RESIZE);
        edge.setOnMouseDragged(e -> width.set(limit(sceneToLocal(e.getSceneX(), 0).getX())));
        setCenter(tree);
        setRight(edge);
    }

    private double limit(double value) {
        return Math.clamp(value, 0, Math.max(0, windowWidth.get() - MIN_REMAINING));
    }

    /** The width the user has chosen. It's shown narrower if the window is too small. */
    DoubleProperty chosenWidth() {
        return width;
    }

    /**
     * Shows which file is current, and any changes to the files on disk.
     *
     * @param file empty if there isn't one
     * @param workingDirectory decides the root if there hasn't been a file yet
     */
    void show(String file, String workingDirectory) {
        File old = current;
        current = file.isEmpty() ? null : new File(file);
        if (current != null || tree.getRoot() == null) {
            setRoot(rootFor(current != null ? current : new File(workingDirectory),
                    new File(System.getProperty("user.home"))));
        }
        boolean wasMissing = current != null && !isFound(current);
        refresh();
        // Otherwise leave it as it is, since the user may have collapsed or scrolled it.
        if (current != null && (wasMissing || !current.equals(old))) {
            reveal();
        }
        select();
    }

    /** Shows any changes to the files on disk. */
    void refresh() {
        if (tree.getRoot() instanceof FileItem root) {
            root.refresh();
        }
    }

    /** The Git repository that a file is in, or else the home directory, or else {@code /}. */
    static File rootFor(File file, File home) {
        File top = file;
        for (File dir = file; dir != null; dir = dir.getParentFile()) {
            // A file rather than a directory in a worktree or submodule.
            if (new File(dir, ".git").exists()) {
                return dir;
            }
            top = dir;
        }
        if (file.toPath().startsWith(home.toPath())) {
            return home;
        }
        // Where the home directory is reached by a symlink, nvim may use its real path.
        try {
            File real = home.getCanonicalFile();
            if (file.toPath().startsWith(real.toPath())) {
                return real;
            }
        } catch (IOException e) {
            // Then it isn't there.
        }
        return top;
    }

    private void setRoot(File file) {
        if (tree.getRoot() != null && tree.getRoot().getValue().equals(file)) {
            return;
        }
        tree.setRoot(roots.computeIfAbsent(file, f -> {
            FileItem root = new FileItem(f);
            root.setExpanded(true);
            // The tree moves its selection when this happens. Later, so as to come after that.
            root.addEventHandler(TreeItem.<File>expandedItemCountChangeEvent(),
                    e -> Platform.runLater(this::select));
            return root;
        }));
    }

    /** The directories from the root's children down to a file, and then the file. */
    private Deque<File> pathTo(File file) {
        File root = tree.getRoot().getValue();
        Deque<File> path = new ArrayDeque<>();
        for (File f = file; f != null; f = f.getParentFile()) {
            if (f.equals(root)) {
                return path;
            }
            path.addFirst(f);
        }
        return new ArrayDeque<>(); // It isn't under the root.
    }

    private boolean isFound(File file) {
        FileItem item = (FileItem) tree.getRoot();
        for (File f : pathTo(file)) {
            item = item.child(f);
            if (item == null) {
                return false;
            }
        }
        return true;
    }

    /** Expands every directory on the way to the current file, and scrolls to it. */
    private void reveal() {
        FileItem item = (FileItem) tree.getRoot();
        item.setExpanded(true);
        for (File f : pathTo(current)) {
            FileItem child = item.child(f);
            if (child == null) {
                break; // A new file, not yet saved.
            }
            child.setExpanded(true);
            item = child;
        }
        FileItem target = item;
        // Later, as the rows aren't laid out yet.
        Platform.runLater(() -> scrollTo(tree.getRow(target)));
    }

    /** Scrolls only if it has to, and then to the middle. */
    private void scrollTo(int row) {
        tree.applyCss();
        tree.layout();
        if (row < 0 || !(tree.lookup(".virtual-flow") instanceof VirtualFlow<?> flow)
                || flow.getFirstVisibleCell() == null) {
            return;
        }
        int first = flow.getFirstVisibleCell().getIndex();
        int last = flow.getLastVisibleCell().getIndex();
        // The last may be only partly visible.
        if (row < first || row >= last) {
            tree.scrollTo(Math.max(0, row - (last - first) / 2));
        }
    }

    /** Selects the current file, or the directory it's in if that's collapsed. */
    private void select() {
        if (current == null) {
            tree.getSelectionModel().clearSelection();
            return;
        }
        FileItem item = (FileItem) tree.getRoot();
        for (File f : pathTo(current)) {
            FileItem child = item.isExpanded() ? item.child(f) : null;
            if (child == null) {
                break;
            }
            item = child;
        }
        tree.getSelectionModel().clearAndSelect(tree.getRow(item));
    }

    private final class FileCell extends TreeCell<File> {
        FileCell() {
            // A filter, to come before the standard behaviour, which would select.
            addEventFilter(MouseEvent.MOUSE_PRESSED, this::onPressed);
        }

        @Override
        protected void updateItem(File file, boolean empty) {
            super.updateItem(file, empty);
            setText(empty || file == null ? null
                    : file.getName().isEmpty() ? file.getPath() : file.getName());
        }

        private void onPressed(MouseEvent e) {
            e.consume();
            TreeItem<File> item = getTreeItem();
            if (item == null || e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            boolean doubleClick = e.getClickCount() == 2;
            if (item.isLeaf()) {
                if (doubleClick) {
                    onOpen.accept(item.getValue());
                }
            } else if (doubleClick || isOnArrow(e)) {
                item.setExpanded(!item.isExpanded());
            }
        }

        private boolean isOnArrow(MouseEvent e) {
            return getDisclosureNode() != null
                    && e.getX() <= getDisclosureNode().getBoundsInParent().getMaxX();
        }
    }
}
