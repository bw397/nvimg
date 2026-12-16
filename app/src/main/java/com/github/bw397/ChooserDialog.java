package com.github.bw397;

import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

/** Chooses from a list, showing each choice in the main window as it's selected. */
abstract class ChooserDialog extends Dialog<ButtonType> {
    /** Stands for whatever the user's nvim config sets. */
    static final String FROM_CONFIG = "";

    final ListView<String> list = new ListView<>();
    private final String key;
    private boolean previewed;

    /** Remembers the choice in the preference named {@code key}. */
    ChooserDialog(String title, String key) {
        this.key = key;
        setTitle(title);
        list.setPrefSize(320, 360);
        ProgressIndicator spinner = new ProgressIndicator();
        spinner.setMaxSize(40, 40);
        Label loading = new Label("Loading…", spinner);
        loading.setContentDisplay(ContentDisplay.TOP);
        loading.setGraphicTextGap(12);
        list.setPlaceholder(loading);
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(String name, boolean empty) {
                super.updateItem(name, empty);
                setText(empty ? null : name.equals(FROM_CONFIG)
                        ? "From Neovim config (" + configName() + ")" : name);
            }
        });
        getDialogPane().setContent(list);
        getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        // The list would otherwise keep these keys to itself.
        list.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) {
                e.consume();
                press(ButtonType.OK);
            } else if (e.getCode() == KeyCode.ESCAPE) {
                e.consume();
                press(ButtonType.CANCEL);
            }
        });
        list.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                press(ButtonType.OK);
            }
        });
        setOnShown(e -> list.requestFocus());
        setOnHidden(e -> finish());
    }

    /** What the user's nvim config sets, for display. */
    abstract String configName();

    /** Shows the selected choice in the main window. */
    abstract void preview();

    /** Puts back what there was before any previews. */
    abstract void undo();

    /** The value to remember for the selected choice; empty for {@link #FROM_CONFIG}. */
    abstract String value();

    /** Call when the list is filled in, to start previewing selections. */
    void selectFirst(String name) {
        list.getSelectionModel().select(name);
        list.scrollTo(Math.max(0, list.getSelectionModel().getSelectedIndex() - 3));
        list.getSelectionModel().selectedItemProperty().addListener((obs, old, now) -> changed());
    }

    /** Call when the choice changes. */
    void changed() {
        if (selected() != null && isShowing()) {
            previewed = true;
            preview();
        }
    }

    String selected() {
        return list.getSelectionModel().getSelectedItem();
    }

    private void press(ButtonType button) {
        ((Button) getDialogPane().lookupButton(button)).fire();
    }

    private void finish() {
        if (!previewed) {
            return;
        }
        if (getResult() == ButtonType.OK) {
            save(value());
        } else {
            undo();
        }
    }

    /** The remembered choice, or empty to leave it to the user's nvim config. */
    static String saved(String key) {
        return preferences().get(key, FROM_CONFIG);
    }

    private void save(String value) {
        preferences().put(key, value);
        try {
            preferences().flush();
        } catch (BackingStoreException e) {
            System.err.println("nvimg: could not save " + key + ": " + e.getMessage());
        }
    }

    private static Preferences preferences() {
        return Preferences.userNodeForPackage(ChooserDialog.class);
    }
}
