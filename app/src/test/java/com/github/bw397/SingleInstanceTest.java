package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SingleInstanceTest {
    @Test
    void filesBecomeAbsolute() {
        String here = Path.of("").toAbsolutePath().toString();
        assertEquals(Optional.of(List.of(here + "/a", "/b/c", "http://x/y")),
                App.filesOnly("d/../a", "/b/c", "http://x/y"));
        assertEquals(Optional.of(List.of()), App.filesOnly());
    }

    @Test
    void nvimOptionsNeedTheirOwnInstance() {
        assertTrue(App.filesOnly("-d", "a", "b").isEmpty());
        assertTrue(App.filesOnly("+5", "a").isEmpty());
        assertEquals(Optional.of(List.of("/-a")), App.filesOnly("--", "/-a"));
    }
}
