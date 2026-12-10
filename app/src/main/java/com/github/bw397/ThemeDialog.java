package com.github.bw397;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

/** Chooses nvim's colorscheme, showing each in the main window as it's selected. */
final class ThemeDialog extends Dialog<ButtonType> {
    /** Stands for whatever theme the user's nvim config sets. */
    private static final String FROM_CONFIG = "";

    /** A colorscheme, and the value of nvim's 'background' to load it with. */
    private record Theme(String name, String background) {
        static Theme of(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            return new Theme((String) map.get("name"), (String) map.get("background"));
        }
    }

    private final ListView<String> list = new ListView<>();
    private final BiConsumer<String, String> apply;
    private boolean previewed;
    private Theme original;
    private Theme config;

    /** Applies themes by passing their name and background to {@code apply}. */
    ThemeDialog(BiConsumer<String, String> apply) {
        this.apply = apply;
        setTitle("Theme");
        list.setPrefSize(260, 360);
        list.setPlaceholder(new Label("Waiting for Neovim…"));
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(String name, boolean empty) {
                super.updateItem(name, empty);
                setText(empty ? null : name.equals(FROM_CONFIG)
                        ? "From Neovim config (" + config.name() + ")" : name);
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

    /** Fills in the list, from theme.lua. */
    void setThemes(Map<?, ?> themes) {
        original = Theme.of(themes.get("current"));
        config = Theme.of(themes.get("config"));
        list.getItems().add(FROM_CONFIG);
        for (Object name : (List<?>) themes.get("names")) {
            list.getItems().add((String) name);
        }
        boolean fromConfig = saved().equals(FROM_CONFIG) && original.equals(config);
        list.getSelectionModel().select(fromConfig ? FROM_CONFIG : original.name());
        list.scrollTo(Math.max(0, list.getSelectionModel().getSelectedIndex() - 3));
        list.getSelectionModel().selectedItemProperty().addListener((obs, old, name) -> {
            if (name != null && isShowing()) {
                previewed = true;
                apply.accept(name.equals(FROM_CONFIG) ? config.name() : name, config.background());
            }
        });
    }

    private void press(ButtonType button) {
        ((Button) getDialogPane().lookupButton(button)).fire();
    }

    private void finish() {
        if (!previewed) {
            return;
        }
        if (getResult() == ButtonType.OK) {
            save(list.getSelectionModel().getSelectedItem());
        } else {
            apply.accept(original.name(), original.background());
        }
    }

    /** The theme to start with, or empty to leave it to the user's nvim config. */
    static String saved() {
        return preferences().get("theme", FROM_CONFIG);
    }

    private static void save(String name) {
        preferences().put("theme", name);
        try {
            preferences().flush();
        } catch (BackingStoreException e) {
            System.err.println("nvimg: could not save theme: " + e.getMessage());
        }
    }

    private static Preferences preferences() {
        return Preferences.userNodeForPackage(ThemeDialog.class);
    }
}
