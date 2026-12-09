package com.github.bw397;

import java.util.Map;

/** How a cell is drawn. A null colour means the default one. */
record Highlight(
        Integer foreground,
        Integer background,
        Integer special,
        boolean reverse,
        boolean bold,
        boolean italic,
        boolean strikethrough,
        Underline underline) {

    enum Underline { NONE, SINGLE, DOUBLE, CURL, DOTTED, DASHED }

    static final Highlight DEFAULT =
            new Highlight(null, null, null, false, false, false, false, Underline.NONE);

    /** From the {@code rgb_attr} map of an {@code hl_attr_define} event. */
    static Highlight fromAttributes(Map<?, ?> attrs) {
        Underline underline = attrs.containsKey("undercurl") ? Underline.CURL
                : attrs.containsKey("underdouble") ? Underline.DOUBLE
                : attrs.containsKey("underdotted") ? Underline.DOTTED
                : attrs.containsKey("underdashed") ? Underline.DASHED
                : attrs.containsKey("underline") ? Underline.SINGLE
                : Underline.NONE;
        return new Highlight(
                color(attrs.get("foreground")),
                color(attrs.get("background")),
                color(attrs.get("special")),
                Boolean.TRUE.equals(attrs.get("reverse")),
                Boolean.TRUE.equals(attrs.get("bold")),
                Boolean.TRUE.equals(attrs.get("italic")),
                Boolean.TRUE.equals(attrs.get("strikethrough")),
                underline);
    }

    private static Integer color(Object value) {
        return value instanceof Long rgb && rgb >= 0 ? rgb.intValue() : null;
    }
}
