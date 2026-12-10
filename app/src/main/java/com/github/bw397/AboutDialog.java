package com.github.bw397;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;

/** Versions, and where things are. */
final class AboutDialog extends Dialog<Void> {
    private static final String REPOSITORY = "https://github.com/bw397/nvimg";

    private final GridPane grid = new GridPane();
    private final TextField nvimVersion = value("");
    private final TextField nvimPath = value("");
    private final TextField config = value("");

    AboutDialog(Consumer<String> openUrl) {
        setTitle("About nvimg");
        Hyperlink link = new Hyperlink(REPOSITORY);
        link.setOnAction(e -> openUrl.accept(REPOSITORY));

        grid.getStyleClass().add("about");
        addHeading("nvimg");
        addRow("Version", value(version()));
        addRow("Settings", value(settingsLocation()));
        addRow("Website", link);
        addHeading("Neovim");
        addRow("Version", nvimVersion);
        addRow("Path", nvimPath);
        addRow("Config", config);
        getDialogPane().setContent(grid);
        getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        setOnShown(e -> getDialogPane().lookupButton(ButtonType.CLOSE).requestFocus());
    }

    /** Fills in what nvim reports: the result of about.lua. */
    void setInfo(Map<?, ?> info) {
        nvimVersion.setText((String) info.get("version"));
        nvimPath.setText((String) info.get("path"));
        config.setText((String) info.get("config"));
    }

    private void addHeading(String text) {
        Label heading = new Label(text);
        heading.getStyleClass().add("heading");
        grid.add(heading, 0, grid.getRowCount(), 2, 1);
    }

    private void addRow(String name, Node value) {
        Label label = new Label(name);
        label.setMinWidth(Label.USE_PREF_SIZE);
        GridPane.setHgrow(value, Priority.ALWAYS);
        grid.addRow(grid.getRowCount(), label, value);
    }

    /** A text field, unlike a label, can be copied from. */
    private static TextField value(String text) {
        TextField field = new TextField(text);
        field.setEditable(false);
        field.setPrefColumnCount(32);
        field.setAlignment(Pos.CENTER_LEFT);
        return field;
    }

    /** Where java.util.prefs, which doesn't say, keeps the theme and window position. */
    private static String settingsLocation() {
        String os = System.getProperty("os.name").toLowerCase();
        String home = System.getProperty("user.home");
        if (os.contains("windows")) {
            return "HKEY_CURRENT_USER\\Software\\JavaSoft\\Prefs\\com\\github\\bw397";
        }
        if (os.contains("mac")) {
            return home + "/Library/Preferences/com.github.bw397.plist";
        }
        return System.getProperty("java.util.prefs.userRoot", home)
                + "/.java/.userPrefs/com/github/bw397";
    }

    /** Filled in by the build. */
    static String version() {
        Properties properties = new Properties();
        try (InputStream in = AboutDialog.class.getResourceAsStream("version.properties")) {
            properties.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties.getProperty("version");
    }
}
