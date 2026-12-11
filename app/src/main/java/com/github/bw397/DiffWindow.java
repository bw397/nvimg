package com.github.bw397;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.value.ObservableValue;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.text.Font;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/** Shows a unified diff in colour. */
final class DiffWindow extends Stage {
    private static final double WIDTH = 900;
    private static final double HEIGHT = 600;

    private final ListView<String> list = new ListView<>();
    private final Map<?, ?> colors;
    private final Function<String, CompletableFuture<?>> action;
    private final Button save = new Button("Save");
    private final Button discard = new Button("Discard");
    private final Label error = new Label();

    /**
     * @param diff the result of diff.lua
     * @param action does "save" or "discard"
     * @param style CSS for the window's colours
     */
    DiffWindow(String title, Map<?, ?> diff, Function<String, CompletableFuture<?>> action,
            Font font, ObservableValue<String> style,
            List<String> stylesheets) {
        colors = (Map<?, ?>) diff.get("colors");
        this.action = action;
        setTitle(diff.get("name") + " - " + title);
        list.setCellFactory(view -> new Line(font));
        list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        list.setPlaceholder(new Label((String) diff.get("message")));
        if (diff.get("lines") instanceof List<?> lines) {
            lines.forEach(line -> list.getItems().add((String) line));
        }

        BorderPane root = new BorderPane(list);
        root.getStyleClass().add("diff");
        save.setDisable(!diff.containsKey("lines"));
        discard.setDisable(!Boolean.TRUE.equals(diff.get("can_discard")));
        save.setOnAction(e -> act("save"));
        discard.setOnAction(e -> act("discard"));
        for (Button button : List.of(save, discard)) {
            button.setMinWidth(Button.USE_PREF_SIZE);
        }
        error.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(error, Priority.ALWAYS);
        HBox buttons = new HBox(error, save, discard);
        buttons.getStyleClass().add("buttons");
        root.setBottom(buttons);
        root.styleProperty().bind(style);
        Scene scene = new Scene(root);
        scene.getStylesheets().setAll(stylesheets);
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::onKey);
        setScene(scene);
    }

    /** Closes this when done, or if it fails says why. */
    private void act(String name) {
        boolean canDiscard = !discard.isDisabled();
        save.setDisable(true);
        discard.setDisable(true);
        error.setText("");
        // nvim may be asking something in its own window, such as whether to overwrite a file that
        // another program has changed.
        PauseTransition waiting = new PauseTransition(Duration.seconds(1));
        waiting.setOnFinished(e -> error.setText("Waiting for Neovim, which may be asking something…"));
        waiting.play();
        action.apply(name).whenComplete((result, failure) -> Platform.runLater(() -> {
            waiting.stop();
            if (failure == null) {
                close();
                return;
            }
            Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
            String message = summary(String.valueOf(cause.getMessage()));
            error.setText(message);
            error.setTooltip(new Tooltip(message));
            save.setDisable(false);
            discard.setDisable(!canDiscard);
        }));
    }

    /** The part of an error from a script that's of interest, without where it came from. */
    static String summary(String error) {
        Matcher vim = Pattern.compile("\\bE\\d+: .*").matcher(error);
        return vim.find() ? vim.group()
                : error.lines().findFirst().orElse("").replaceFirst("^(Lua|Error executing lua): ", "");
    }

    /**
     * Shows this in the middle of another window. Left to itself, JavaFX would put it on the primary
     * screen, which might not be the one that window's on.
     */
    void showOver(Window other) {
        double middleX = other.getX() + other.getWidth() / 2;
        double middleY = other.getY() + other.getHeight() / 2;
        Rectangle2D screen = Screen.getScreens().stream().map(Screen::getVisualBounds)
                .filter(bounds -> bounds.contains(middleX, middleY)).findFirst()
                .orElseGet(() -> Screen.getPrimary().getVisualBounds());
        double width = Math.min(WIDTH, screen.getWidth());
        double height = Math.min(HEIGHT, screen.getHeight());
        setWidth(width);
        setHeight(height);
        setX(Math.clamp(middleX - width / 2, screen.getMinX(), screen.getMaxX() - width));
        setY(Math.clamp(middleY - height / 2, screen.getMinY(), screen.getMaxY() - height));
        show();
    }

    private void onKey(KeyEvent e) {
        if (e.getCode() == KeyCode.ESCAPE || KeyCombination.keyCombination("Shortcut+W").match(e)) {
            e.consume();
            close();
        } else if (KeyCombination.keyCombination("Shortcut+S").match(e)) {
            e.consume();
            save.fire();
        } else if (KeyCombination.keyCombination("Shortcut+C").match(e)) {
            e.consume();
            ClipboardContent content = new ClipboardContent();
            content.putString(String.join("\n", list.getSelectionModel().getSelectedItems()));
            Clipboard.getSystemClipboard().setContent(content);
        }
    }

    private final class Line extends ListCell<String> {
        Line(Font font) {
            setFont(font);
        }

        @Override
        protected void updateItem(String line, boolean empty) {
            super.updateItem(line, empty);
            setText(empty ? null : line);
            String color = empty ? "" : color(line);
            setStyle(color.isEmpty() ? "" : "-fx-text-fill: " + color + ";");
        }

        private String color(String line) {
            // The first two lines are the names of the files.
            String kind = getIndex() < 2 || line.startsWith("@@") ? "hunk"
                    : line.startsWith("+") ? "added"
                    : line.startsWith("-") ? "removed"
                    : "";
            return kind.isEmpty() ? "" : (String) colors.get(kind);
        }
    }
}
