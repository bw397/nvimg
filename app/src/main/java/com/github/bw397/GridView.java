package com.github.bw397;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontPosture;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;

/** Draws a {@link Screen}'s grid of cells. */
final class GridView extends Region {
    private static final List<String> PREFERRED_FONTS = List.of(
            "JetBrains Mono", "Cascadia Mono", "Source Code Pro", "Menlo", "Consolas",
            "DejaVu Sans Mono", "Noto Sans Mono", "Liberation Mono");
    /** In pixels, as JavaFX sizes fonts; from a whole number of points, as 'guifont' sizes them. */
    private static final double DEFAULT_FONT_SIZE = pixels(11);
    /** How long to look for monospaced fonts in each frame. */
    private static final long SCAN_SLICE_NANOS = 8_000_000;

    /** A font with whether its characters are all exactly one cell wide. */
    private record Face(Font font, boolean matchesCell) {}

    private record Paints(Color foreground, Color background, Color special) {}

    private final Screen screen;
    private final BiConsumer<Integer, Integer> onGridSize;
    private final Canvas canvas = new Canvas();
    private final Map<Integer, Color> colors = new HashMap<>();
    private final Face[] faces = new Face[4]; // Indexed by bold (1) | italic (2).

    private String family = defaultFamily();
    private double fontSize = DEFAULT_FONT_SIZE;
    private String appliedGuiFont = "";
    private double fontScale;
    private double cellWidth;
    private double cellHeight;
    private double baseline;
    private boolean focused = true;
    private boolean clearAll = true;
    private int paintedRows;
    private int paintedBackground;

    /** @param onGridSize given (columns, rows) whenever the space available changes */
    GridView(Screen screen, BiConsumer<Integer, Integer> onGridSize) {
        this.screen = screen;
        this.onGridSize = onGridSize;
        getChildren().add(canvas);
        setMinSize(0, 0);
        measureFont();
    }

    void setWindowFocused(boolean value) {
        focused = value;
        screen.markCursorDirty();
    }

    int columnAt(double x) {
        return Math.clamp((int) (x / cellWidth), 0, Math.max(0, screen.cols() - 1));
    }

    int rowAt(double y) {
        return Math.clamp((int) (y / cellHeight), 0, Math.max(0, screen.rows() - 1));
    }

    @Override
    protected void layoutChildren() {
        if (fontScale != scale()) {
            measureFont();
        }
        if (canvas.getWidth() != getWidth() || canvas.getHeight() != getHeight()) {
            canvas.setWidth(getWidth());
            canvas.setHeight(getHeight());
        }
        repaintAll();
        reportGridSize();
        // Also paint now: this may be too late in the pulse for the usual paint.
        paint();
    }

    private void repaintAll() {
        clearAll = true;
        screen.markAllDirty();
    }

    private void reportGridSize() {
        if (getWidth() > 0 && getHeight() > 0) {
            onGridSize.accept(
                    Math.max(1, (int) (getWidth() / cellWidth)),
                    Math.max(1, (int) (getHeight() / cellHeight)));
        }
    }

    // ---- Fonts ----

    /** Applies nvim's 'guifont' option, such as {@code Source Code Pro:h12}, if it changed. */
    void applyGuiFont(String guiFont) {
        if (guiFont.equals(appliedGuiFont)) {
            return;
        }
        appliedGuiFont = guiFont;
        family = defaultFamily();
        fontSize = DEFAULT_FONT_SIZE;
        for (String candidate : guiFont.split(",")) {
            String[] parts = candidate.strip().split(":");
            String name = parts[0].replace('_', ' ');
            if (!name.isEmpty() && !isInstalled(name)) {
                continue;
            }
            if (!name.isEmpty()) {
                family = name;
            }
            for (int i = 1; i < parts.length; i++) {
                if (parts[i].matches("h\\d+(\\.\\d+)?")) {
                    double points = Double.parseDouble(parts[i].substring(1));
                    fontSize = Math.clamp(pixels(points), 4, 200);
                }
            }
            break;
        }
        measureFont();
        repaintAll();
        reportGridSize();
    }

    Font font() {
        return faces[0].font();
    }

    String fontFamily() {
        return family;
    }

    double fontPoints() {
        return fontSize * 72 / 96;
    }

    private static double pixels(double points) {
        return points * 96 / 72;
    }

    /** {@link #monospacedFamilies}, once found. */
    private static List<String> monospaced;

    /**
     * Passes the installed fonts whose characters are all the same width to {@code done}. Finding
     * them loads every font, which takes a while the first time, so it's spread over several
     * frames to leave the window responsive. Fonts installed later aren't seen.
     */
    static void monospacedFamilies(Consumer<List<String>> done) {
        if (monospaced != null) {
            done.accept(monospaced);
            return;
        }
        Iterator<String> families = Font.getFamilies().iterator();
        List<String> found = new ArrayList<>();
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                long end = System.nanoTime() + SCAN_SLICE_NANOS;
                while (families.hasNext() && System.nanoTime() < end) {
                    String name = families.next();
                    if (textWidth(name, "iiii") == textWidth(name, "MMMM")) {
                        found.add(name);
                    }
                }
                if (!families.hasNext()) {
                    stop();
                    monospaced = List.copyOf(found);
                    done.accept(monospaced);
                }
            }
        }.start();
    }

    private static double textWidth(String family, String text) {
        Text sample = new Text(text);
        sample.setFont(Font.font(family, 100));
        return sample.getLayoutBounds().getWidth();
    }

    private static boolean isInstalled(String family) {
        return Font.getFamilies().stream().anyMatch(family::equalsIgnoreCase);
    }

    private static String defaultFamily() {
        return PREFERRED_FONTS.stream().filter(GridView::isInstalled).findFirst()
                .orElse("Monospaced");
    }

    private void measureFont() {
        fontScale = scale();
        for (int i = 0; i < faces.length; i++) {
            Font font = Font.font(
                    family,
                    (i & 1) != 0 ? FontWeight.BOLD : FontWeight.NORMAL,
                    (i & 2) != 0 ? FontPosture.ITALIC : FontPosture.REGULAR,
                    fontSize);
            Text sample = new Text("M".repeat(100));
            sample.setFont(font);
            double width = sample.getLayoutBounds().getWidth() / 100;
            if (i == 0) {
                cellWidth = width;
                // Whole device pixels, so that rows meet without seams.
                cellHeight = Math.ceil(sample.getLayoutBounds().getHeight() * fontScale) / fontScale;
                baseline = snap(sample.getBaselineOffset());
            }
            Text narrow = new Text("i".repeat(100));
            narrow.setFont(font);
            double narrowWidth = narrow.getLayoutBounds().getWidth() / 100;
            faces[i] = new Face(font,
                    Math.abs(width - cellWidth) < 0.01 && Math.abs(narrowWidth - cellWidth) < 0.01);
        }
    }

    private double scale() {
        return getScene() != null && getScene().getWindow() != null
                ? getScene().getWindow().getOutputScaleX() : 1;
    }

    /** Rounds to a device pixel, so that fills have crisp edges and leave no seams. */
    private double snap(double value) {
        return Math.round(value * fontScale) / fontScale;
    }

    // ---- Painting ----

    /** Redraws whatever has changed. */
    void paint() {
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setTextBaseline(VPos.BASELINE);
        if (screen.rows() != paintedRows || screen.defaultBackground() != paintedBackground) {
            // The space below the last row needs repainting too.
            paintedRows = screen.rows();
            paintedBackground = screen.defaultBackground();
            repaintAll();
        }
        if (clearAll) {
            clearAll = false;
            g.setFill(color(screen.defaultBackground()));
            g.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        }
        BitSet dirty = screen.dirtyRows();
        for (int row = dirty.nextSetBit(0); row >= 0 && row < screen.rows();
                row = dirty.nextSetBit(row + 1)) {
            paintRow(g, row);
            if (row == screen.cursorRow() && screen.cursorVisible()) {
                paintCursor(g);
            }
        }
        dirty.clear();
    }

    private void paintRow(GraphicsContext g, int row) {
        int cols = screen.cols();
        g.setFill(color(screen.defaultBackground()));
        g.fillRect(0, row * cellHeight, canvas.getWidth(), cellHeight);

        // All backgrounds before any text, so that glyphs may overhang into the next cell.
        for (int start = 0, end; start < cols; start = end) {
            end = runEnd(row, start);
            Color background = paints(screen.highlightId(row, start)).background();
            if (!background.equals(color(screen.defaultBackground()))) {
                fillCells(g, row, start, end, background);
            }
        }
        for (int start = 0, end; start < cols; start = end) {
            end = runEnd(row, start);
            Highlight highlight = screen.highlight(screen.highlightId(row, start));
            Paints paints = paints(screen.highlightId(row, start));
            paintText(g, row, start, end, highlight, paints.foreground());
            paintLines(g, row, start, end, highlight, paints);
        }
    }

    /** The end of the run of same-highlighted cells beginning at {@code start}. */
    private int runEnd(int row, int start) {
        int id = screen.highlightId(row, start);
        int end = start + 1;
        while (end < screen.cols() && screen.highlightId(row, end) == id) {
            end++;
        }
        return end;
    }

    private void fillCells(GraphicsContext g, int row, int start, int end, Color fill) {
        double x = snap(start * cellWidth);
        g.setFill(fill);
        g.fillRect(x, row * cellHeight, snap(end * cellWidth) - x, cellHeight);
    }

    private void paintText(
            GraphicsContext g, int row, int start, int end, Highlight highlight, Color fill) {
        Face face = faces[(highlight.bold() ? 1 : 0) | (highlight.italic() ? 2 : 0)];
        double y = row * cellHeight + baseline;
        g.setFont(face.font());
        g.setFill(fill);
        StringBuilder run = new StringBuilder();
        int runStart = start;
        for (int col = start; col < end; col++) {
            String text = screen.text(row, col);
            // ASCII can be drawn many cells at a time. Anything else may come from a fallback
            // font with other widths, so is placed individually to stay on the grid.
            if (face.matchesCell() && text.length() == 1 && text.charAt(0) < 0x7F) {
                if (run.isEmpty()) {
                    runStart = col;
                }
                run.append(text);
                continue;
            }
            drawRun(g, run, runStart, y);
            if (!text.isBlank()) {
                g.fillText(text, col * cellWidth, y);
            }
        }
        drawRun(g, run, runStart, y);
    }

    private void drawRun(GraphicsContext g, StringBuilder run, int col, double y) {
        if (!run.isEmpty()) {
            String text = run.toString();
            if (!text.isBlank()) {
                g.fillText(text, col * cellWidth, y);
            }
            run.setLength(0);
        }
    }

    private void paintLines(
            GraphicsContext g, int row, int start, int end, Highlight highlight, Paints paints) {
        double x0 = snap(start * cellWidth);
        double x1 = snap(end * cellWidth);
        g.setLineWidth(1);
        if (highlight.strikethrough()) {
            double y = snap(row * cellHeight + baseline * 0.7) + 0.5;
            g.setStroke(paints.foreground());
            g.strokeLine(x0, y, x1, y);
        }
        if (highlight.underline() == Highlight.Underline.NONE) {
            return;
        }
        g.setStroke(paints.special());
        double bottom = (row + 1) * cellHeight;
        double y = Math.min(snap(row * cellHeight + baseline) + 2.5, bottom - 0.5);
        switch (highlight.underline()) {
            case DOUBLE -> {
                g.strokeLine(x0, y - 1, x1, y - 1);
                g.strokeLine(x0, Math.min(y + 1, bottom - 0.5), x1, Math.min(y + 1, bottom - 0.5));
            }
            case CURL -> {
                g.beginPath();
                g.moveTo(x0, y);
                for (double x = x0; x <= x1; x++) {
                    g.lineTo(x, Math.min(y + 1.5 * Math.sin((x - x0) * 2 * Math.PI / cellWidth),
                            bottom - 0.5));
                }
                g.stroke();
            }
            case DOTTED, DASHED -> {
                double dash = highlight.underline() == Highlight.Underline.DOTTED ? 1 : 4;
                g.setLineDashes(dash, 2);
                g.strokeLine(x0, y, x1, y);
                g.setLineDashes();
            }
            default -> g.strokeLine(x0, y, x1, y);
        }
    }

    private void paintCursor(GraphicsContext g) {
        int row = screen.cursorRow();
        int col = screen.cursorCol();
        boolean wide = col + 1 < screen.cols() && screen.text(row, col + 1).isEmpty();
        int end = col + (wide ? 2 : 1);
        double x = snap(col * cellWidth);
        double y = row * cellHeight;
        double width = snap(end * cellWidth) - x;

        // Without a highlight of its own, the cursor is the cell in reverse.
        Screen.CursorStyle style = screen.cursorStyle();
        int cellId = screen.highlightId(row, col);
        Paints cell = paints(cellId);
        boolean own = style.highlightId() != 0;
        Color fill = own ? paints(style.highlightId()).background() : cell.foreground();
        Color over = own ? paints(style.highlightId()).foreground() : cell.background();

        if (!focused) {
            g.setStroke(fill);
            g.setLineWidth(1);
            g.strokeRect(x + 0.5, y + 0.5, width - 1, cellHeight - 1);
            return;
        }
        g.setFill(fill);
        switch (style.shape()) {
            case "vertical" ->
                    g.fillRect(x, y, Math.max(1, snap(width * style.percentage() / 100)), cellHeight);
            case "horizontal" -> {
                double height = Math.max(1, snap(cellHeight * style.percentage() / 100));
                g.fillRect(x, y + cellHeight - height, width, height);
            }
            default -> {
                g.fillRect(x, y, width, cellHeight);
                paintText(g, row, col, end, screen.highlight(cellId), over);
            }
        }
    }

    private Paints paints(int highlightId) {
        Highlight h = screen.highlight(highlightId);
        int fg = h.foreground() != null ? h.foreground() : screen.defaultForeground();
        int bg = h.background() != null ? h.background() : screen.defaultBackground();
        int sp = h.special() != null ? h.special() : fg;
        return h.reverse()
                ? new Paints(color(bg), color(fg), color(sp))
                : new Paints(color(fg), color(bg), color(sp));
    }

    private Color color(int rgb) {
        return colors.computeIfAbsent(rgb,
                c -> Color.rgb((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF));
    }
}
