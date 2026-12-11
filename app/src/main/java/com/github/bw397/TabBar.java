package com.github.bw397;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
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
    private final Map<String, LongConsumer> menuItems;
    private ContextMenu menu;
    /** The handles of tabs with unsaved changes. */
    private Set<Object> modified = Set.of();
    /** The handle of nvim's current tab. */
    private long current;
    private boolean updating;
    /** Whether a tab's close button is being clicked. */
    private boolean closing;

    /** @param menuItems what right-clicking a tab offers to do with it */
    TabBar(LongConsumer onSelect, LongConsumer onClose, Runnable onNew,
            Map<String, LongConsumer> menuItems) {
        this.onClose = onClose;
        this.menuItems = menuItems;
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
            if (!updating && !closing && tab != null) {
                onSelect.accept((Long) tab.getUserData());
            }
        });
    }

    void update(List<Screen.TabInfo> infos, long current) {
        this.current = current;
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
        } finally {
            updating = false;
        }
        selectCurrent();
    }

    private void selectCurrent() {
        updating = true;
        Tab selected = tabsByHandle.get(current);
        if (selected != null) {
            pane.getSelectionModel().select(selected);
        }
        updating = false;
    }

    /** Which tabs, by handle, to mark as having unsaved changes at the next {@link #update}. */
    void setModified(List<?> handles) {
        modified = Set.copyOf(handles);
    }

    private Tab createTab(long handle) {
        Tab tab = new Tab();
        tab.setUserData(handle);
        tab.setContextMenu(createMenu(handle));
        tab.setOnCloseRequest(e -> {
            e.consume();
            // As that's consumed, the same click goes on to select the tab, which may be gone by then.
            closing = true;
            Platform.runLater(() -> {
                closing = false;
                selectCurrent();
            });
            onClose.accept(handle);
        });
        return tab;
    }

    private ContextMenu createMenu(long handle) {
        ContextMenu result = new ContextMenu();
        menuItems.forEach((name, action) -> {
            MenuItem item = new MenuItem(name);
            item.setOnAction(e -> action.accept(handle));
            result.getItems().add(item);
        });
        result.setOnShowing(e -> menu = result);
        return result;
    }

    /** Whether a tab's menu is open, so needs the keyboard. */
    boolean isMenuShowing() {
        return menu != null && menu.isShowing();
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
