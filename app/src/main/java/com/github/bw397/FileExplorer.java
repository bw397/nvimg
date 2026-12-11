package com.github.bw397;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.value.ObservableDoubleValue;
import javafx.event.EventTarget;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * A tree of files, ways to filter them above and below it, and a right-hand edge that can be dragged.
 * What's selected is always nvim's current file: clicks don't select, they only open files and expand
 * directories.
 */
final class FileExplorer extends BorderPane {
    private static final double DEFAULT_WIDTH = 220;
    /** Always leave at least this much of the window for nvim. */
    private static final double MIN_REMAINING = 200;

    private final TextField filter = new TextField();
    /** Shown only for a Git repository. */
    private final CheckBox hideIgnored = new CheckBox("Hide gitignored files");
    /** Shown only for anything else. */
    private final CheckBox hideDotFiles = new CheckBox("Hide dot files");
    private final TreeView<File> tree = new TreeView<>();
    private final DoubleProperty width = new SimpleDoubleProperty(DEFAULT_WIDTH);
    private final ObservableDoubleValue windowWidth;
    private final Consumer<File> onOpen;
    /** Kept so that going back to a root finds the same directories expanded. */
    private final Map<File, FileItem> roots = new HashMap<>();
    /** What Git ignores, by root. */
    private final Map<File, Set<File>> ignored = new HashMap<>();
    private boolean findingIgnored;
    private boolean findIgnoredAgain;
    /** Null if it isn't a file, such as help or a new tab. */
    private File current;
    private boolean selectScheduled;

    /** @param onFilterDone should move the focus off the filter */
    FileExplorer(ObservableDoubleValue windowWidth, Consumer<File> onOpen, Runnable onFilterDone) {
        this.windowWidth = windowWidth;
        this.onOpen = onOpen;
        getStyleClass().add("file-explorer");
        tree.setFocusTraversable(false);
        tree.setMinWidth(0);
        tree.prefWidthProperty().bind(Bindings.createDoubleBinding(
                () -> limit(width.get()), width, windowWidth));
        tree.setCellFactory(view -> new FileCell());

        filter.setPromptText("Filter files");
        filter.setFocusTraversable(false);
        filter.setMinWidth(0);
        filter.textProperty().addListener((obs, old, text) -> {
            refilter();
        });
        filter.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                filter.clear();
            }
            if (e.getCode() == KeyCode.ESCAPE || e.getCode() == KeyCode.ENTER) {
                e.consume();
                onFilterDone.run();
            }
        });

        setUpCheckBox(hideIgnored, true);
        setUpCheckBox(hideDotFiles, false);

        Region edge = new Region();
        edge.getStyleClass().add("edge");
        edge.setCursor(Cursor.H_RESIZE);
        edge.setOnMouseDragged(e -> width.set(limit(sceneToLocal(e.getSceneX(), 0).getX())));
        VBox files = new VBox(filter, tree, hideIgnored, hideDotFiles);
        VBox.setVgrow(tree, Priority.ALWAYS);
        files.setMinWidth(0);
        files.prefWidthProperty().bind(tree.prefWidthProperty());
        setCenter(files);
        setRight(edge);
    }

    /** @param forRepository whether it's shown when the root is a Git repository, or when it isn't */
    private void setUpCheckBox(CheckBox box, boolean forRepository) {
        box.setSelected(true);
        box.setFocusTraversable(false);
        box.setMinWidth(0);
        box.setMaxWidth(Double.MAX_VALUE);
        box.visibleProperty().bind(Bindings.createBooleanBinding(
                () -> tree.getRoot() != null
                        && isRepository(tree.getRoot().getValue()) == forRepository,
                tree.rootProperty()));
        box.managedProperty().bind(box.visibleProperty());
        box.selectedProperty().addListener((obs, old, hide) -> {
            findIgnored();
            refilter();
            if (current != null) {
                reveal();
            }
        });
    }

    private double limit(double value) {
        return Math.clamp(value, 0, Math.max(0, windowWidth.get() - MIN_REMAINING));
    }

    /** Where the user types a filter. It needs the keyboard while it has the focus. */
    TextField filter() {
        return filter;
    }

    /** Directories show whatever the filter is, as what's in them may not have been read. */
    private boolean isShown(FileItem item) {
        return !isHidden(item.getValue())
                && (!item.isLeaf() || matches(item.getValue(), filter.getText()));
    }

    private boolean isHidden(File file) {
        return isIgnored(file) || hideDotFiles.isVisible() && hideDotFiles.isSelected()
                && file.getName().startsWith(".");
    }

    /** Whether to hide a file for being ignored. One in an ignored directory isn't itself ignored. */
    private boolean isIgnored(File file) {
        return hideIgnored.isVisible() && hideIgnored.isSelected()
                && (file.getName().equals(".git") // Git doesn't count its own as ignored.
                        || ignored.getOrDefault(tree.getRoot().getValue(), Set.of()).contains(file));
    }

    private void refilter() {
        if (tree.getRoot() instanceof FileItem root) {
            root.refreshAll();
            select();
        }
    }

    /** Asks Git again what it ignores, and then shows any difference. */
    private void findIgnored() {
        if (!hideIgnored.isVisible() || !hideIgnored.isSelected()) {
            return;
        }
        if (findingIgnored) {
            findIgnoredAgain = true;
            return;
        }
        findingIgnored = true;
        File root = tree.getRoot().getValue();
        Thread.ofVirtual().start(() -> {
            Set<File> found = Set.of();
            try {
                found = GitIgnore.list(root);
            } catch (IOException | InterruptedException e) {
                // Then show everything.
            }
            Set<File> result = found;
            Platform.runLater(() -> onIgnoredFound(root, result));
        });
    }

    private void onIgnoredFound(File root, Set<File> found) {
        findingIgnored = false;
        Set<File> old = ignored.put(root, found);
        if (tree.getRoot().getValue().equals(root) && !found.equals(old)) {
            refilter();
            if (old == null && current != null) {
                reveal(); // As it may have moved.
            }
        }
        if (findIgnoredAgain) {
            findIgnoredAgain = false;
            findIgnored();
        }
    }

    static boolean matches(File file, String text) {
        return file.getName().toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT));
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
        boolean wasMissing = current != null && matches(current, filter.getText())
                && pathTo(current).stream().noneMatch(this::isHidden) && !isFound(current);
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
            findIgnored();
        }
    }

    /** The Git repository that a file is in, or else the home directory, or else {@code /}. */
    static File rootFor(File file, File home) {
        File top = file;
        for (File dir = file; dir != null; dir = dir.getParentFile()) {
            if (isRepository(dir)) {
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

    private static boolean isRepository(File dir) {
        return new File(dir, ".git").exists(); // It's a file in a worktree or submodule.
    }

    private void setRoot(File file) {
        if (tree.getRoot() != null && tree.getRoot().getValue().equals(file)) {
            return;
        }
        boolean isNew = !roots.containsKey(file);
        tree.setRoot(roots.computeIfAbsent(file, f -> {
            FileItem root = new FileItem(f, this::isShown);
            // The tree moves its selection when this happens. Later, so as to come after that.
            root.addEventHandler(TreeItem.<File>expandedItemCountChangeEvent(),
                    e -> selectLater());
            return root;
        }));
        // Not before it's the root, which decides what to hide.
        if (isNew) {
            tree.getRoot().setExpanded(true);
        }
    }

    /** Just once, however many directories are being expanded or collapsed. */
    private void selectLater() {
        if (!selectScheduled) {
            selectScheduled = true;
            Platform.runLater(() -> {
                selectScheduled = false;
                select();
            });
        }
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

    /** Selects the current file, or the directory it's in if it isn't shown. */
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
        /** After a directory's name, when the mouse is over it. */
        private final HBox buttons = new HBox(
                button("expand-all", "Expand all", FileItem::expandAll),
                button("collapse-all", "Collapse all", FileItem::collapseAll));

        FileCell() {
            setContentDisplay(ContentDisplay.RIGHT);
            buttons.getStyleClass().add("buttons");
            buttons.visibleProperty().bind(hoverProperty());
            // A filter, to come before the standard behaviour, which would select.
            addEventFilter(MouseEvent.MOUSE_PRESSED, this::onPressed);
        }

        private Button button(String styleClass, String tooltip, Consumer<FileItem> action) {
            Region icon = new Region();
            icon.getStyleClass().add("icon");
            Button button = new Button(null, icon);
            button.getStyleClass().setAll("button", styleClass);
            button.setFocusTraversable(false);
            button.setTooltip(new Tooltip(tooltip));
            button.setOnAction(e -> action.accept((FileItem) getTreeItem()));
            return button;
        }

        @Override
        protected void updateItem(File file, boolean empty) {
            super.updateItem(file, empty);
            setText(empty || file == null ? null
                    : file.getName().isEmpty() ? file.getPath() : file.getName());
            TreeItem<File> item = getTreeItem();
            setGraphic(empty || item == null || item.isLeaf() ? null : buttons);
        }

        private void onPressed(MouseEvent e) {
            if (isOnButton(e.getTarget())) {
                return;
            }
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

        private boolean isOnButton(EventTarget target) {
            for (Node node = target instanceof Node n ? n : null; node != null && node != this;
                    node = node.getParent()) {
                if (node instanceof Button) {
                    return true;
                }
            }
            return false;
        }

        private boolean isOnArrow(MouseEvent e) {
            return getDisclosureNode() != null
                    && e.getX() <= getDisclosureNode().getBoundsInParent().getMaxX();
        }
    }
}
