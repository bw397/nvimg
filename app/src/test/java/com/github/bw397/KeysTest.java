package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.Test;

class KeysTest {
    private static String pressed(KeyCode code, boolean shift, boolean ctrl, boolean alt) {
        return Keys.pressed(new KeyEvent(
                KeyEvent.KEY_PRESSED, "", "", code, shift, ctrl, alt, false));
    }

    private static String typed(String text, boolean ctrl, boolean alt) {
        return Keys.typed(new KeyEvent(
                KeyEvent.KEY_TYPED, text, "", KeyCode.UNDEFINED, false, ctrl, alt, false));
    }

    @Test
    void specialKeys() {
        assertEquals("<Esc>", pressed(KeyCode.ESCAPE, false, false, false));
        assertEquals("<S-Tab>", pressed(KeyCode.TAB, true, false, false));
        assertEquals("<C-Left>", pressed(KeyCode.LEFT, false, true, false));
    }

    @Test
    void chords() {
        assertEquals("<C-w>", pressed(KeyCode.W, false, true, false));
        assertEquals("<C-S-w>", pressed(KeyCode.W, true, true, false));
        assertEquals("<M-W>", pressed(KeyCode.W, true, false, true));
        assertEquals("<C-]>", pressed(KeyCode.CLOSE_BRACKET, false, true, false));
        assertEquals("<D-s>", Keys.pressed(new KeyEvent(
                KeyEvent.KEY_PRESSED, "", "", KeyCode.S, false, false, false, true)));
        assertEquals("<C-^>", pressed(KeyCode.DIGIT6, true, true, false));
        assertNull(typed("w", false, true));
        assertNull(typed("\u0017", true, false));
    }

    @Test
    void plainTextComesFromTypedEvents() {
        assertNull(pressed(KeyCode.A, false, false, false));
        assertEquals("a", typed("a", false, false));
        assertEquals("é", typed("é", false, false));
        assertEquals("<lt>", typed("<", false, false));
        assertNull(typed("\r", false, false));
    }
}
