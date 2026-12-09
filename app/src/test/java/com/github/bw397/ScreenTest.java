package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ScreenTest {
    private final Screen screen = new Screen();

    @BeforeEach
    void setUp() {
        screen.apply(List.of(List.of("grid_resize", List.of(1L, 4L, 3L))));
        line(0, "a");
        line(1, "b");
        line(2, "c");
    }

    private void line(long row, String text) {
        screen.apply(List.of(List.of("grid_line",
                List.of(1L, row, 0L, List.of(List.of(text, 0L, 4L)), false))));
    }

    private void scroll(long top, long bottom, long left, long right, long count) {
        screen.apply(List.of(List.of("grid_scroll",
                List.of(1L, top, bottom, left, right, count, 0L))));
    }

    private String row(int row) {
        StringBuilder sb = new StringBuilder();
        for (int col = 0; col < screen.cols(); col++) {
            sb.append(screen.text(row, col));
        }
        return sb.toString();
    }

    @Test
    void lineCellsInheritHighlightAndRepeat() {
        screen.apply(List.of(List.of("grid_line", List.of(1L, 0L, 0L,
                List.of(List.of("x", 7L), List.of("y"), List.of("z", 8L, 2L)), false))));
        assertEquals("xyzz", row(0));
        assertEquals(7, screen.highlightId(0, 1));
        assertEquals(8, screen.highlightId(0, 3));
    }

    @Test
    void scrollsUpAndDown() {
        scroll(0, 3, 0, 4, 1);
        assertEquals("bbbb", row(0));
        assertEquals("cccc", row(1));
        line(2, "d");
        scroll(0, 3, 0, 4, -1);
        assertEquals("bbbb", row(1));
        assertEquals("cccc", row(2));
    }

    @Test
    void scrollsOnlyTheRegion() {
        scroll(0, 2, 1, 3, 1);
        assertEquals("abba", row(0));
        assertEquals("bbbb", row(1));
        assertEquals("cccc", row(2));
    }

    @Test
    void resizeKeepsContent() {
        screen.apply(List.of(List.of("grid_resize", List.of(1L, 5L, 2L))));
        assertEquals("aaaa ", row(0));
        assertEquals(2, screen.rows());
    }

    @Test
    void tracksTabs() {
        screen.apply(List.of(List.of("tabline_update", List.of(2L,
                List.of(Map.of("tab", 1L, "name", "a"), Map.of("tab", 2L, "name", "b")),
                1L, List.of()))));
        assertEquals(2, screen.currentTab());
        assertEquals(List.of(new Screen.TabInfo(1, "a"), new Screen.TabInfo(2, "b")),
                screen.tabs());
    }

    @Test
    void flushIsReportedOnce() {
        assertFalse(screen.takeFlushed());
        screen.apply(List.of(List.of("flush", List.of())));
        assertTrue(screen.takeFlushed());
        assertFalse(screen.takeFlushed());
    }
}
