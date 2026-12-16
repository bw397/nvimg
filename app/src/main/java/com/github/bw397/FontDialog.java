package com.github.bw397;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** Chooses nvim's 'guifont'. */
final class FontDialog extends ChooserDialog {
    private static final String KEY = "font";
    private static final double MIN_POINTS = 5;
    private static final double MAX_POINTS = 72;

    private final Consumer<String> apply;
    private final String family;
    private final Spinner<Double> size;
    private String original;
    private String config;

    /**
     * Applies fonts by passing a value for 'guifont' to {@code apply}. The family and size in
     * points are those now in use, which 'guifont' may not say.
     */
    FontDialog(String family, double points, Consumer<String> apply) {
        super("Font", KEY);
        this.family = family;
        this.apply = apply;
        size = new Spinner<>(MIN_POINTS, MAX_POINTS, points, 1);
        size.setPrefWidth(100);
        size.setDisable(true);
        HBox sizeRow = new HBox(8, new Label("Size"), size);
        sizeRow.setAlignment(Pos.CENTER_LEFT);
        VBox.setVgrow(list, Priority.ALWAYS);
        getDialogPane().setContent(new VBox(8, list, sizeRow));
    }

    /** The 'guifont' to start with, or empty. */
    static String saved() {
        return saved(KEY);
    }

    /**
     * Fills in the list. The fonts in nvim are from font.lua; {@code families} are those to
     * choose from.
     */
    void setFonts(Map<?, ?> fonts, List<String> families) {
        original = (String) fonts.get("current");
        config = (String) fonts.get("config");
        list.getItems().add(FROM_CONFIG);
        list.getItems().addAll(families);
        if (list.getItems().stream().noneMatch(family::equalsIgnoreCase)) {
            list.getItems().add(1, family);
        }
        boolean fromConfig = saved().equals(FROM_CONFIG) && original.equals(config);
        selectFirst(fromConfig ? FROM_CONFIG : list.getItems().stream()
                .filter(family::equalsIgnoreCase).findFirst().orElseThrow());
        size.disableProperty().bind(
                list.getSelectionModel().selectedItemProperty().isEqualTo(FROM_CONFIG));
        size.valueProperty().addListener((obs, old, now) -> changed());
    }

    @Override
    String configName() {
        // The first of the alternatives is enough.
        return config.isEmpty() ? "default" : config.split(",")[0];
    }

    @Override
    void preview() {
        apply.accept(selected().equals(FROM_CONFIG) ? config : value());
    }

    @Override
    void undo() {
        apply.accept(original);
    }

    @Override
    String value() {
        return selected().equals(FROM_CONFIG) ? "" : guiFont(selected(), size.getValue());
    }

    static String guiFont(String family, double points) {
        return family + ":h" + BigDecimal.valueOf(points).stripTrailingZeros().toPlainString();
    }
}
