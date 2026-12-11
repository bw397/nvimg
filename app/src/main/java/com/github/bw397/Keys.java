package com.github.bw397;

import static java.util.Map.entry;

import java.util.Map;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

/** Translates JavaFX key events to nvim key notation (see {@code :help key-notation}). */
final class Keys {
    private static final boolean WINDOWS =
            System.getProperty("os.name").toLowerCase().contains("windows");

    static final boolean MAC = System.getProperty("os.name").toLowerCase().contains("mac");

    /** What nvim calls the modifier for our shortcuts: Command on a Mac, and Ctrl elsewhere. */
    static final String SHORTCUT = MAC ? "D" : "C";

    private static final Map<KeyCode, String> SPECIAL = Map.ofEntries(
            entry(KeyCode.ENTER, "CR"),
            entry(KeyCode.ESCAPE, "Esc"),
            entry(KeyCode.BACK_SPACE, "BS"),
            entry(KeyCode.TAB, "Tab"),
            entry(KeyCode.DELETE, "Del"),
            entry(KeyCode.INSERT, "Insert"),
            entry(KeyCode.HOME, "Home"),
            entry(KeyCode.END, "End"),
            entry(KeyCode.PAGE_UP, "PageUp"),
            entry(KeyCode.PAGE_DOWN, "PageDown"),
            entry(KeyCode.UP, "Up"),
            entry(KeyCode.DOWN, "Down"),
            entry(KeyCode.LEFT, "Left"),
            entry(KeyCode.RIGHT, "Right"),
            entry(KeyCode.KP_UP, "Up"),
            entry(KeyCode.KP_DOWN, "Down"),
            entry(KeyCode.KP_LEFT, "Left"),
            entry(KeyCode.KP_RIGHT, "Right"),
            entry(KeyCode.F1, "F1"),
            entry(KeyCode.F2, "F2"),
            entry(KeyCode.F3, "F3"),
            entry(KeyCode.F4, "F4"),
            entry(KeyCode.F5, "F5"),
            entry(KeyCode.F6, "F6"),
            entry(KeyCode.F7, "F7"),
            entry(KeyCode.F8, "F8"),
            entry(KeyCode.F9, "F9"),
            entry(KeyCode.F10, "F10"),
            entry(KeyCode.F11, "F11"),
            entry(KeyCode.F12, "F12"));

    /**
     * Unshifted and shifted characters, needed only for Ctrl/Alt chords, for which JavaFX
     * gives no usable text. The shifted ones assume a US layout.
     */
    private static final Map<KeyCode, String> PUNCTUATION = Map.ofEntries(
            entry(KeyCode.DIGIT0, "0)"),
            entry(KeyCode.DIGIT1, "1!"),
            entry(KeyCode.DIGIT2, "2@"),
            entry(KeyCode.DIGIT3, "3#"),
            entry(KeyCode.DIGIT4, "4$"),
            entry(KeyCode.DIGIT5, "5%"),
            entry(KeyCode.DIGIT6, "6^"),
            entry(KeyCode.DIGIT7, "7&"),
            entry(KeyCode.DIGIT8, "8*"),
            entry(KeyCode.DIGIT9, "9("),
            entry(KeyCode.OPEN_BRACKET, "[{"),
            entry(KeyCode.CLOSE_BRACKET, "]}"),
            entry(KeyCode.BACK_SLASH, "\\|"),
            entry(KeyCode.SLASH, "/?"),
            entry(KeyCode.MINUS, "-_"),
            entry(KeyCode.EQUALS, "=+"),
            entry(KeyCode.COMMA, ",<"),
            entry(KeyCode.PERIOD, ".>"),
            entry(KeyCode.SEMICOLON, ";:"),
            entry(KeyCode.QUOTE, "'\""),
            entry(KeyCode.BACK_QUOTE, "`~"));

    private Keys() {}

    /** For KEY_PRESSED. Null means it is a character key, left for its KEY_TYPED event. */
    static String pressed(KeyEvent e) {
        KeyCode code = e.getCode();
        String special = SPECIAL.get(code);
        if (special != null) {
            String modifiers = modifiers(e, e.isShiftDown());
            return "<" + modifiers + special + ">";
        }
        if (!isChord(e)) {
            return null;
        }
        if (code == KeyCode.SPACE) {
            return "<" + modifiers(e, e.isShiftDown()) + "Space>";
        }
        if (code.isLetterKey()) {
            String letter = code.getChar().toLowerCase();
            // With Alt, shift shows in the letter's case; Ctrl ignores case so needs the S-.
            boolean ctrl = e.isControlDown();
            return "<" + modifiers(e, e.isShiftDown() && ctrl)
                    + (e.isShiftDown() && !ctrl ? letter.toUpperCase() : letter) + ">";
        }
        String pair = PUNCTUATION.get(code);
        if (pair != null) {
            char c = pair.charAt(e.isShiftDown() ? 1 : 0);
            return "<" + modifiers(e, false) + (c == '<' ? "lt" : String.valueOf(c)) + ">";
        }
        return null;
    }

    /** For KEY_TYPED. Null means there is nothing to send. */
    static String typed(KeyEvent e) {
        String text = e.getCharacter();
        if (isChord(e) || text.isEmpty() || text.equals(KeyEvent.CHAR_UNDEFINED)
                || Character.isISOControl(text.charAt(0))) {
            return null;
        }
        return text.replace("<", "<lt>");
    }

    private static boolean isChord(KeyEvent e) {
        if (WINDOWS && e.isControlDown() && e.isAltDown()) {
            return false; // AltGr, which types characters.
        }
        return e.isControlDown() || e.isAltDown() || e.isMetaDown();
    }

    private static String modifiers(KeyEvent e, boolean shift) {
        return (e.isControlDown() ? "C-" : "")
                + (e.isAltDown() ? "M-" : "")
                + (e.isMetaDown() ? "D-" : "")
                + (shift ? "S-" : "");
    }
}
