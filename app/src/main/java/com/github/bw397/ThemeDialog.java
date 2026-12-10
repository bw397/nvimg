package com.github.bw397;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/** Chooses nvim's colorscheme. */
final class ThemeDialog extends ChooserDialog {
    private static final String KEY = "theme";

    /** A colorscheme, and the value of nvim's 'background' to load it with. */
    private record Theme(String name, String background) {
        static Theme of(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            return new Theme((String) map.get("name"), (String) map.get("background"));
        }
    }

    private final BiConsumer<String, String> apply;
    private Theme original;
    private Theme config;

    /** Applies themes by passing their name and background to {@code apply}. */
    ThemeDialog(BiConsumer<String, String> apply) {
        super("Theme", KEY);
        this.apply = apply;
    }

    /** The colorscheme to start with, or empty. */
    static String saved() {
        return saved(KEY);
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
        selectFirst(fromConfig ? FROM_CONFIG : original.name());
    }

    @Override
    String configName() {
        return config.name();
    }

    @Override
    void preview() {
        String name = selected();
        apply.accept(name.equals(FROM_CONFIG) ? config.name() : name, config.background());
    }

    @Override
    void undo() {
        apply.accept(original.name(), original.background());
    }

    @Override
    String value() {
        return selected();
    }
}
