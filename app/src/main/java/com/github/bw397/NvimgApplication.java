package com.github.bw397;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.event.EventTarget;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.Clipboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.stage.Modality;
import javafx.stage.Stage;

/** The main window: nvim's tabs above nvim's screen, with a file explorer to the left. */
public final class NvimgApplication extends Application {
    private static final KeyCombination PASTE = Keys.MAC
            ? new KeyCodeCombination(KeyCode.V, KeyCombination.META_DOWN, KeyCombination.SHIFT_ANY)
            // Needs the Shift, as Ctrl-V alone is nvim's.
            : new KeyCodeCombination(
                    KeyCode.V, KeyCombination.CONTROL_DOWN, KeyCombination.SHIFT_DOWN);
    /** Space to the left and right of the text, in pixels. */
    private static final double TEXT_PADDING = 8;
    /** JavaFX reports this much scrolling for one notch of a mouse wheel. */
    private static final double WHEEL_NOTCH = 40;

    /** Arguments that have nvim do what keys.lua defines. */
    static final List<String> MAP_KEYS = List.of("--cmd", "lua _nvimg_map_keys()");

    /** Set before launch, as JavaFX does the instantiating. */
    static Optional<SingleInstance> singleInstance = Optional.empty();

    private final Screen screen = new Screen();
    private final Queue<List<?>> redraws = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean redrawScheduled = new AtomicBoolean();
    private final BorderPane root = new BorderPane();
    /** CSS that sets the colours to go with nvim's, for this window and its dialogs. */
    private final StringProperty colors = new SimpleStringProperty("");
    private final MenuButton menu = new MenuButton("☰");
    private Stage stage;
    private WindowState windowState;
    private NvimBinary binary;
    /** Changes only on the FX thread, when switching to another nvim. */
    private volatile NvimRpc nvim;
    private List<String> nvimArgs;
    /** The arguments for the nvim to start when this one quits, or null to quit too. */
    private List<String> nextArgs;
    private boolean listening;
    private GridView grid;
    private TabBar tabBar;
    private FileExplorer explorer;
    private int attachedCols;
    private int attachedRows;
    private int themedBackground = -1;
    private double scrolled;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        nvimArgs = nvimArgs(getParameters().getRaw());
        if (!startNvim()) {
            Platform.exit();
            return;
        }

        grid = new GridView(screen, this::resizeNvim);
        tabBar = new TabBar(
                handle -> call("nvim_set_current_tabpage", handle),
                handle -> callScript("close.lua", handle),
                () -> call("nvim_command", "tabnew"),
                tabMenu());
        tabBar.getChildren().add(createMenu());
        explorer = new FileExplorer(root.widthProperty(),
                file -> callScript("open_files.lua", List.of(file.getPath())),
                grid::requestFocus);
        explorer.filter().focusedProperty().addListener((obs, old, focused) -> updateCursor());
        root.styleProperty().bind(colors);
        root.setLeft(explorer);
        root.setCenter(new BorderPane(grid, tabBar, null, null, null));
        BorderPane.setMargin(grid, new Insets(0, TEXT_PADDING, 0, TEXT_PADDING));

        Scene scene = new Scene(root, 1100, 750);
        scene.getStylesheets().add(
                NvimgApplication.class.getResource("nvimg.css").toExternalForm());
        // Filters, so that nvim gets every key before any control but the file filter can act on it.
        scene.addEventFilter(KeyEvent.ANY, this::onKey);
        scene.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (explorer.filter().isFocused() && !isInFilter(e.getTarget())) {
                grid.requestFocus(); // Clicking anywhere else goes back to typing in nvim.
            }
        });
        grid.addEventHandler(MouseEvent.ANY, this::onMouse);
        grid.addEventHandler(ScrollEvent.SCROLL, this::onScroll);
        scene.addPreLayoutPulseListener(() -> {
            if (screen.takeFlushed()) {
                grid.paint();
            }
        });

        stage.focusedProperty().addListener((obs, old, focused) -> {
            updateCursor();
            if (attachedCols > 0) {
                nvim.notify("nvim_ui_set_focus", focused);
            }
            if (focused) {
                explorer.refresh();
            }
        });
        stage.setOnCloseRequest(e -> {
            if (!nvim.isClosed()) {
                e.consume();
                quit();
            }
        });
        stage.setTitle("nvimg");
        stage.setScene(scene);
        windowState = new WindowState(stage, explorer.chosenWidth());
        windowState.restore();
        stage.show();
        windowState.track();
    }

    /** Returns false if there's no nvim to start and the user would rather quit. */
    private boolean startNvim() {
        // Or closing the dialog would count as closing the last window, which quits.
        Platform.setImplicitExit(false);
        try {
            while (true) {
                binary = NvimBinary.chosen();
                try {
                    connect();
                    return true;
                } catch (IOException e) {
                    NvimDialog dialog = new NvimDialog(null, problem(e));
                    dialog.setResizable(true);
                    if (dialog.showAndWait().orElse(null) != ButtonType.OK) {
                        return false;
                    }
                }
            }
        } finally {
            Platform.setImplicitExit(true);
        }
    }

    private String problem(IOException e) {
        if (binary.managed()) {
            return NvimBinary.installedVersion().isEmpty()
                    ? "The Neovim that nvimg installed is missing."
                    : "Could not start the Neovim that nvimg installed: " + e.getMessage();
        }
        return NvimBinary.findOnPath().isEmpty()
                ? "Neovim was not found. nvimg can install it for you, from Neovim's releases on "
                        + "GitHub."
                : "Could not start Neovim: " + e.getMessage();
    }

    private void connect() throws IOException {
        binary.check();
        List<String> args = new ArrayList<>(MAP_KEYS);
        args.addAll(nvimArgs);
        nvim = new NvimRpc(binary, args, this::onNotification,
                () -> Platform.runLater(this::onNvimExit));
        // Before a UI attaches, so before nvim starts up.
        nvim.notify("nvim_exec_lua", NvimRpc.script("theme.lua"),
                List.of("start", ThemeDialog.saved()));
        nvim.notify("nvim_exec_lua", NvimRpc.script("font.lua"),
                List.of("start", FontDialog.saved()));
        nvim.notify("nvim_exec_lua", NvimRpc.script("current_file.lua"), List.of());
        nvim.notify("nvim_exec_lua", NvimRpc.script("keys.lua"),
                List.of(NvimRpc.script("close.lua"), Keys.SHORTCUT));
    }

    // ---- Menu ----

    private MenuButton createMenu() {
        MenuItem theme = new MenuItem("Theme…");
        theme.setOnAction(e -> showThemes());
        MenuItem font = new MenuItem("Font…");
        font.setOnAction(e -> showFonts());
        MenuItem version = new MenuItem("Neovim version…");
        version.setOnAction(e -> showVersions());
        MenuItem nvimgVersion = new MenuItem("nvimg version…");
        nvimgVersion.setOnAction(e -> show(new NvimgDialog()));
        MenuItem settings = new MenuItem("Edit Neovim settings");
        settings.setOnAction(e -> editSettings());
        MenuItem about = new MenuItem("About nvimg");
        about.setOnAction(e -> showAbout());
        MenuItem quit = new MenuItem("Quit");
        quit.setOnAction(e -> quit());
        menu.getItems().addAll(theme, font, version, nvimgVersion, settings,
                new SeparatorMenuItem(), about, new SeparatorMenuItem(), quit);
        menu.getStyleClass().add("app-menu");
        menu.setFocusTraversable(false);
        menu.setMaxHeight(Double.MAX_VALUE);
        menu.setMinWidth(MenuButton.USE_PREF_SIZE);
        return menu;
    }

    private void showAbout() {
        AboutDialog dialog = new AboutDialog(getHostServices()::showDocument);
        show(dialog);
        callScript("about.lua").thenAccept(
                info -> Platform.runLater(() -> dialog.setInfo((Map<?, ?>) info)));
    }

    private void showThemes() {
        ThemeDialog dialog = new ThemeDialog(
                (name, background) -> callScript("theme.lua", "apply", name, background));
        show(dialog);
        callScript("theme.lua", "list").thenAccept(
                themes -> Platform.runLater(() -> dialog.setThemes((Map<?, ?>) themes)));
    }

    private void showFonts() {
        FontDialog dialog = new FontDialog(grid.fontFamily(), grid.fontPoints(),
                font -> callScript("font.lua", "apply", font));
        show(dialog);
        CompletableFuture<Object> fonts = callScript("font.lua", "get");
        GridView.monospacedFamilies(families -> fonts.thenAccept(font -> Platform.runLater(
                () -> dialog.setFonts((Map<?, ?>) font, families))));
    }

    private void showVersions() {
        NvimDialog dialog = new NvimDialog(binary, "");
        dialog.resultProperty().addListener((obs, old, result) -> {
            if (result == ButtonType.OK && !NvimBinary.chosen().equals(binary)) {
                switchNvim();
            }
        });
        show(dialog);
    }

    /** Restarts with the chosen nvim, with the same tabs. Asks first if there are unsaved changes. */
    private void switchNvim() {
        Path session;
        try {
            session = Files.createTempFile("nvimg-session", ".vim");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        session.toFile().deleteOnExit();
        List<String> args = argsWithSession(getParameters().getRaw(), session.toString());
        callScript("save_session.lua", session.toString()).thenRun(() -> Platform.runLater(() -> {
            nextArgs = args;
            NvimRpc quitting = nvim;
            call("nvim_command", "confirm qall").whenComplete((result, error) -> {
                if (!quitting.isClosed()) { // It was cancelled.
                    Platform.runLater(() -> nextArgs = null);
                }
            });
        }));
    }

    /** The arguments to restart with, given the original ones. */
    static List<String> argsWithSession(List<String> args, String session) {
        if (args.contains("-d")) {
            return args; // Sessions don't remember diffs.
        }
        List<String> result = new ArrayList<>(List.of("-S", session));
        // The session has the files, but not any options.
        if (App.filesOnly(args.toArray(String[]::new)).isEmpty()) {
            result.addAll(args);
        }
        return result;
    }

    private void onNvimExit() {
        if (nextArgs == null) {
            Platform.exit();
            return;
        }
        nvimArgs = nvimArgs(nextArgs);
        nextArgs = null;
        if (!startNvim()) {
            Platform.exit();
            return;
        }
        screen.restart();
        int cols = attachedCols;
        attachedCols = 0;
        resizeNvim(cols, attachedRows);
    }

    private void editSettings() {
        callScript("config_file.lua").thenAccept(
                file -> callScript("open_files.lua", List.of(file)));
    }

    /** nvim prompts if there are unsaved changes, and we close when it exits. */
    private void quit() {
        call("nvim_command", "confirm qall");
    }

    private Map<String, LongConsumer> tabMenu() {
        Map<String, LongConsumer> items = new LinkedHashMap<>(); // In this order.
        items.put("Diff to saved", tab -> showDiff("diff to saved", tab, "saved"));
        items.put("Git diff", tab -> showDiff("Git diff", tab, "git"));
        return items;
    }

    private void showDiff(String title, long tab, String against) {
        callScript("diff.lua", tab, against).thenAccept(result -> Platform.runLater(() -> {
            Map<?, ?> diff = (Map<?, ?>) result;
            new DiffWindow(title, diff,
                    action -> request("diff.lua", diff.get("buffer"), against, action, diff.get("path")),
                    grid.font(), colors, stage.getScene().getStylesheets()).showOver(stage);
        }));
    }

    /** Shows a dialog at once, as nvim may not be able to answer yet with what goes in it. */
    private void show(Dialog<?> dialog) {
        dialog.initOwner(stage);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.getDialogPane().getStylesheets().setAll(stage.getScene().getStylesheets());
        dialog.getDialogPane().styleProperty().bind(colors);
        dialog.setResizable(true);
        dialog.show();
    }

    /** Has nvim open each file in its own tab, except when diffing, which needs them together. */
    static List<String> nvimArgs(List<String> args) {
        List<String> result = new ArrayList<>(args);
        if (!args.contains("-d")) {
            result.addFirst("-p"); // First, so that -o or -O can override it.
        }
        return result;
    }

    @Override
    public void stop() {
        if (windowState != null) {
            windowState.save();
        }
        if (nvim != null) {
            nvim.close();
        }
    }

    // ---- From nvim ----

    private void onNotification(String method, List<?> params) {
        if (method.equals("nvimg_file")) {
            Platform.runLater(
                    () -> explorer.show((String) params.get(0), (String) params.get(1)));
        }
        if (!method.equals("redraw")) {
            return;
        }
        redraws.add(params);
        if (redrawScheduled.compareAndSet(false, true)) {
            Platform.runLater(this::applyRedraws);
        }
    }

    private void applyRedraws() {
        redrawScheduled.set(false);
        for (List<?> params; (params = redraws.poll()) != null; ) {
            screen.apply(params);
        }
        grid.applyGuiFont(screen.guiFont());
        tabBar.update(screen.tabs(), screen.currentTab());
        explorer.setTab(screen.currentTab(),
                screen.tabs().stream().map(Screen.TabInfo::handle).toList());
        if (screen.takeTabsUpdated()) {
            updateModifiedTabs();
        }
        stage.setTitle(screen.title().isEmpty() ? "nvimg" : screen.title());
        if (themedBackground != screen.defaultBackground()) {
            // The standard JavaFX theme derives all of its colours from this one.
            themedBackground = screen.defaultBackground();
            colors.set("-fx-base: #%06x; -fx-background-color: -fx-base;".formatted(themedBackground));
            root.requestLayout();
        }
        Platform.requestNextPulse();
    }

    /** nvim reports its tabs when one becomes modified or is saved, but not which one. */
    private void updateModifiedTabs() {
        callScript("modified_tabs.lua").thenAccept(tabs -> Platform.runLater(() -> {
            tabBar.setModified((List<?>) tabs);
            tabBar.update(screen.tabs(), screen.currentTab());
        }));
    }

    // ---- To nvim ----

    private void resizeNvim(int cols, int rows) {
        if (cols == attachedCols && rows == attachedRows) {
            return;
        }
        if (attachedCols == 0) {
            nvim.request("nvim_ui_attach", cols, rows,
                    Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                    .whenComplete((result, error) -> {
                        if (error == null) {
                            Platform.runLater(this::listen);
                        } else if (!nvim.isClosed()) {
                            error.printStackTrace();
                        }
                    });
            nvim.notify("nvim_ui_set_focus", stage.isFocused());
        } else {
            nvim.notify("nvim_ui_try_resize", cols, rows);
        }
        attachedCols = cols;
        attachedRows = rows;
    }

    private void listen() {
        if (!listening) {
            listening = true;
            singleInstance.ifPresent(i -> i.listen(this::openFiles));
        }
    }

    /** Takes the files of a later launch. Called on another thread. */
    private void openFiles(List<String> files) {
        if (!files.isEmpty()) {
            callScript("open_files.lua", files);
        }
        Platform.runLater(() -> {
            stage.setIconified(false);
            stage.toFront();
            stage.requestFocus();
        });
    }

    /** Makes an API call, showing any error as an nvim message. */
    private CompletableFuture<Object> call(String method, Object... args) {
        return nvim.request(method, args).whenComplete((result, error) -> {
            if (error == null || nvim.isClosed()) {
                return;
            }
            Throwable cause = error instanceof CompletionException ? error.getCause() : error;
            nvim.notify("nvim_echo",
                    List.of(List.of(String.valueOf(cause.getMessage()), "ErrorMsg")),
                    true, Map.of());
            // A tab click may have been refused: show nvim's actual current tab again.
            Platform.runLater(() -> tabBar.update(screen.tabs(), screen.currentTab()));
        });
    }

    private CompletableFuture<Object> callScript(String name, Object... args) {
        return call("nvim_exec_lua", script(name), List.of(args));
    }

    /** Runs a script, leaving any error to the caller to show. */
    private CompletableFuture<Object> request(String name, Object... args) {
        return nvim.request("nvim_exec_lua", script(name), List.of(args));
    }

    private static String script(String name) {
        try {
            return NvimRpc.script(name);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Draws nvim's cursor according to whether keys go to nvim. */
    private void updateCursor() {
        grid.setWindowFocused(stage.isFocused() && !explorer.filter().isFocused());
        grid.paint();
    }

    private boolean isInFilter(EventTarget target) {
        for (Node node = target instanceof Node n ? n : null; node != null; node = node.getParent()) {
            if (node == explorer.filter()) {
                return true;
            }
        }
        return false;
    }

    private void onKey(KeyEvent e) {
        if (menu.isShowing() || tabBar.isMenuShowing() || explorer.filter().isFocused()) {
            return;
        }
        e.consume();
        if (e.getEventType() == KeyEvent.KEY_PRESSED && PASTE.match(e)) {
            String text = Clipboard.getSystemClipboard().getString();
            if (text != null) {
                call("nvim_paste", text, true, -1);
            }
            return;
        }
        String keys = e.getEventType() == KeyEvent.KEY_PRESSED ? Keys.pressed(e)
                : e.getEventType() == KeyEvent.KEY_TYPED ? Keys.typed(e)
                : null;
        if (keys != null) {
            nvim.notify("nvim_input", keys);
        }
    }

    private void onMouse(MouseEvent e) {
        String action = e.getEventType() == MouseEvent.MOUSE_PRESSED ? "press"
                : e.getEventType() == MouseEvent.MOUSE_DRAGGED ? "drag"
                : e.getEventType() == MouseEvent.MOUSE_RELEASED ? "release"
                : null;
        MouseButton source = e.getButton();
        String button = source == MouseButton.PRIMARY ? "left"
                : source == MouseButton.SECONDARY ? "right"
                : source == MouseButton.MIDDLE ? "middle"
                : null;
        if (action != null && button != null) {
            sendMouse(button, action, e.isControlDown(), e.isAltDown(), e.isShiftDown(),
                    e.getX(), e.getY());
        }
    }

    private void onScroll(ScrollEvent e) {
        // Touchpads scroll in small steps, so add them up.
        scrolled += e.getDeltaY();
        for (; Math.abs(scrolled) >= WHEEL_NOTCH; scrolled -= Math.copySign(WHEEL_NOTCH, scrolled)) {
            sendMouse("wheel", scrolled > 0 ? "up" : "down",
                    e.isControlDown(), e.isAltDown(), e.isShiftDown(), e.getX(), e.getY());
        }
    }

    private void sendMouse(String button, String action, boolean ctrl, boolean alt, boolean shift,
            double x, double y) {
        String modifiers = (ctrl ? "C" : "") + (alt ? "A" : "") + (shift ? "S" : "");
        nvim.notify("nvim_input_mouse",
                button, action, modifiers, 0, grid.rowAt(y), grid.columnAt(x));
    }
}
