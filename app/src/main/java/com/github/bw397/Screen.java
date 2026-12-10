package com.github.bw397;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What nvim wants on screen, built up from its {@code redraw} events (see {@code :help ui}).
 * Has no JavaFX dependencies. Not thread safe: use from one thread only.
 */
final class Screen {
    record TabInfo(long handle, String name) {}

    record CursorStyle(String shape, int percentage, int highlightId) {
        static final CursorStyle BLOCK = new CursorStyle("block", 100, 0);
    }

    private int rows;
    private int cols;
    private String[][] text = new String[0][0];
    private int[][] highlightIds = new int[0][0];

    private final Map<Integer, Highlight> highlights = new HashMap<>();
    private int defaultForeground = 0xFFFFFF;
    private int defaultBackground = 0x000000;

    private int cursorRow;
    private int cursorCol;
    private boolean busy;
    private List<CursorStyle> cursorStyles = List.of();
    private int modeIndex;

    private List<TabInfo> tabs = List.of();
    private long currentTab;
    private boolean tabsUpdated;
    private String title = "";
    private String guiFont = "";

    private final BitSet dirtyRows = new BitSet();
    private boolean flushed;

    int rows() { return rows; }
    int cols() { return cols; }

    /** The cell's character; empty for the right half of a double-width character. */
    String text(int row, int col) { return text[row][col]; }
    int highlightId(int row, int col) { return highlightIds[row][col]; }

    Highlight highlight(int id) { return highlights.getOrDefault(id, Highlight.DEFAULT); }
    int defaultForeground() { return defaultForeground; }
    int defaultBackground() { return defaultBackground; }

    int cursorRow() { return cursorRow; }
    int cursorCol() { return cursorCol; }
    boolean cursorVisible() { return !busy && cursorRow < rows && cursorCol < cols; }

    CursorStyle cursorStyle() {
        return modeIndex < cursorStyles.size() ? cursorStyles.get(modeIndex) : CursorStyle.BLOCK;
    }

    List<TabInfo> tabs() { return tabs; }
    long currentTab() { return currentTab; }
    String title() { return title; }
    String guiFont() { return guiFont; }

    /** Rows changed since the last paint. The painter clears this. */
    BitSet dirtyRows() { return dirtyRows; }

    void markAllDirty() { dirtyRows.set(0, rows); }

    void markCursorDirty() { dirtyRows.set(cursorRow); }

    /** Whether nvim has finished a frame since the last call. */
    boolean takeFlushed() {
        boolean result = flushed;
        flushed = false;
        return result;
    }

    /** Whether nvim has reported its tabs since the last call. */
    boolean takeTabsUpdated() {
        boolean result = tabsUpdated;
        tabsUpdated = false;
        return result;
    }

    /** Forgets what a new nvim won't say it has changed. */
    void restart() {
        busy = false;
        modeIndex = 0;
    }

    /** Applies the parameters of one {@code redraw} notification. */
    void apply(List<?> updates) {
        for (Object update : updates) {
            // [name, args, args, ...]: one event, repeated for each argument list.
            List<?> event = (List<?>) update;
            String name = (String) event.get(0);
            for (int i = 1; i < event.size(); i++) {
                apply(name, (List<?>) event.get(i));
            }
        }
    }

    private void apply(String name, List<?> a) {
        switch (name) {
            case "grid_resize" -> resize(integer(a, 1), integer(a, 2));
            case "grid_clear" -> clear();
            case "grid_line" -> line(integer(a, 1), integer(a, 2), (List<?>) a.get(3));
            case "grid_scroll" -> scroll(
                    integer(a, 1), integer(a, 2), integer(a, 3), integer(a, 4), integer(a, 5));
            case "grid_cursor_goto" -> {
                markCursorDirty();
                cursorRow = integer(a, 1);
                cursorCol = integer(a, 2);
                markCursorDirty();
            }
            case "default_colors_set" -> {
                defaultForeground = orElse(integer(a, 0), 0xFFFFFF);
                defaultBackground = orElse(integer(a, 1), 0x000000);
                markAllDirty();
            }
            case "hl_attr_define" -> {
                Highlight previous = highlights.put(
                        integer(a, 0), Highlight.fromAttributes((Map<?, ?>) a.get(1)));
                if (previous != null) {
                    markAllDirty();
                }
            }
            case "mode_info_set" -> {
                cursorStyles = ((List<?>) a.get(1)).stream()
                        .map(mode -> cursorStyle((Map<?, ?>) mode))
                        .toList();
                markCursorDirty();
            }
            case "mode_change" -> {
                modeIndex = integer(a, 1);
                markCursorDirty();
            }
            case "busy_start", "busy_stop" -> {
                busy = name.equals("busy_start");
                markCursorDirty();
            }
            case "tabline_update" -> {
                tabsUpdated = true;
                currentTab = (Long) a.get(0);
                tabs = ((List<?>) a.get(1)).stream()
                        .map(tab -> (Map<?, ?>) tab)
                        .map(tab -> new TabInfo((Long) tab.get("tab"), (String) tab.get("name")))
                        .toList();
            }
            case "set_title" -> title = (String) a.get(0);
            case "option_set" -> {
                if ("guifont".equals(a.get(0))) {
                    guiFont = (String) a.get(1);
                }
            }
            case "flush" -> flushed = true;
            default -> { } // Not relevant to this UI.
        }
    }

    private void resize(int newCols, int newRows) {
        String[][] oldText = text;
        int[][] oldIds = highlightIds;
        int keepRows = Math.min(rows, newRows);
        int keepCols = Math.min(cols, newCols);
        rows = newRows;
        cols = newCols;
        text = new String[rows][cols];
        highlightIds = new int[rows][cols];
        clear();
        for (int row = 0; row < keepRows; row++) {
            System.arraycopy(oldText[row], 0, text[row], 0, keepCols);
            System.arraycopy(oldIds[row], 0, highlightIds[row], 0, keepCols);
        }
    }

    private void clear() {
        for (int row = 0; row < rows; row++) {
            java.util.Arrays.fill(text[row], " ");
            java.util.Arrays.fill(highlightIds[row], 0);
        }
        markAllDirty();
    }

    private void line(int row, int col, List<?> cells) {
        int id = 0;
        for (Object item : cells) {
            // [text, highlight (default: same as previous cell), repeat (default: 1)]
            List<?> cell = (List<?>) item;
            if (cell.size() > 1) {
                id = integer(cell, 1);
            }
            int repeat = cell.size() > 2 ? integer(cell, 2) : 1;
            for (int i = 0; i < repeat && col < cols; i++, col++) {
                text[row][col] = (String) cell.get(0);
                highlightIds[row][col] = id;
            }
        }
        dirtyRows.set(row);
    }

    /** Moves the given region up by {@code count} rows, or down if negative. */
    private void scroll(int top, int bottom, int left, int right, int count) {
        int width = right - left;
        List<Integer> order = new ArrayList<>();
        for (int row = top; row < bottom; row++) {
            if (row + count >= top && row + count < bottom) {
                order.add(row);
            }
        }
        // Copy in the direction that doesn't overwrite rows before they've been moved.
        for (int row : count > 0 ? order : order.reversed()) {
            System.arraycopy(text[row + count], left, text[row], left, width);
            System.arraycopy(highlightIds[row + count], left, highlightIds[row], left, width);
        }
        dirtyRows.set(top, bottom);
    }

    private static CursorStyle cursorStyle(Map<?, ?> mode) {
        return new CursorStyle(
                mode.get("cursor_shape") instanceof String s ? s : "block",
                mode.get("cell_percentage") instanceof Long p && p > 0 ? p.intValue() : 100,
                mode.get("attr_id") instanceof Long id ? id.intValue() : 0);
    }

    private static int integer(List<?> args, int index) {
        return ((Long) args.get(index)).intValue();
    }

    private static int orElse(int color, int fallback) {
        return color >= 0 ? color : fallback;
    }
}
