package com.github.bw397;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;
import javafx.scene.control.Button;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

/**
 * Shows nvim's tab pages. nvim owns the tabs: clicks here only ask it for a change, and the
 * display follows when {@link #update} is called with the result.
 */
final class TabBar extends HBox {
    private final TabPane pane = new TabPane();
    private final Map<Long, Tab> tabsByHandle = new HashMap<>();
    private final LongConsumer onClose;
    /** The handles of tabs with unsaved changes. */
    private Set<Object> modified = Set.of();
    private boolean updating;

    TabBar(LongConsumer onSelect, LongConsumer onClose, Runnable onNew) {
        this.onClose = onClose;
        getStyleClass().add("tab-bar");
        pane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        pane.setFocusTraversable(false);
        pane.setMinWidth(0);
        HBox.setHgrow(pane, Priority.ALWAYS);

        Button newTab = new Button("+");
        newTab.getStyleClass().add("new-tab");
        newTab.setFocusTraversable(false);
        newTab.setMaxHeight(Double.MAX_VALUE);
        newTab.setTooltip(new Tooltip("New tab"));
        newTab.setOnAction(e -> onNew.run());
        getChildren().addAll(pane, newTab);

        pane.getSelectionModel().selectedItemProperty().addListener((obs, old, tab) -> {
            if (!updating && tab != null) {
                onSelect.accept((Long) tab.getUserData());
            }
        });
    }

    void update(List<Screen.TabInfo> infos, long current) {
        updating = true;
        try {
            List<Tab> tabs = infos.stream()
                    .map(info -> tabsByHandle.computeIfAbsent(info.handle(), this::createTab))
                    .toList();
            tabsByHandle.keySet().retainAll(
                    infos.stream().map(Screen.TabInfo::handle).collect(Collectors.toSet()));
            if (!pane.getTabs().equals(tabs)) {
                pane.getTabs().setAll(tabs);
            }
            for (int i = 0; i < tabs.size(); i++) {
                String name = infos.get(i).name();
                Tab tab = tabs.get(i);
                String text = (modified.contains(infos.get(i).handle()) ? "● " : "") + label(name);
                if (!Objects.equals(tab.getText(), text)) {
                    tab.setText(text);
                }
                if (tab.getTooltip() == null || !tab.getTooltip().getText().equals(name)) {
                    tab.setTooltip(new Tooltip(name));
                }
            }
            Tab selected = tabsByHandle.get(current);
            if (selected != null) {
                pane.getSelectionModel().select(selected);
            }
        } finally {
            updating = false;
        }
    }

    /** Which tabs, by handle, to mark as having unsaved changes at the next {@link #update}. */
    void setModified(List<?> handles) {
        modified = Set.copyOf(handles);
    }

    private Tab createTab(long handle) {
        Tab tab = new Tab();
        tab.setUserData(handle);
        tab.setOnCloseRequest(e -> {
            e.consume();
            onClose.accept(handle);
        });
        return tab;
    }

    /** Just the file's name; the tooltip has the rest. */
    static String label(String name) {
        if (name.isEmpty()) {
            return "[No Name]";
        }
        String trimmed = name.length() > 1 && name.endsWith("/")
                ? name.substring(0, name.length() - 1) : name;
        return trimmed.substring(trimmed.lastIndexOf('/') + 1);
    }
}
