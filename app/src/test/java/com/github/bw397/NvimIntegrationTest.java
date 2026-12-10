package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs a real nvim, without user config. Skipped where nvim isn't installed. */
class NvimIntegrationTest {
    @TempDir
    Path dir;

    private final BlockingQueue<List<?>> redraws = new LinkedBlockingQueue<>();
    private final Screen screen = new Screen();
    private NvimRpc nvim;

    @BeforeEach
    void start() throws Exception {
        Path file = Files.writeString(dir.resolve("Hello.java"),
                "public class Hello {\n    String s = \"text\"; // note\n}\n");
        try {
            nvim = new NvimRpc(List.of("--clean", "-n", file.toString()),
                    (method, params) -> redraws.add(params), () -> {});
        } catch (IOException e) {
            assumeTrue(false, "nvim is not installed");
        }
        nvim.request("nvim_ui_attach", 80, 20,
                Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                .get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void stop() {
        if (nvim != null) {
            nvim.close();
        }
    }

    private void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            List<?> params = redraws.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            assertTrue(params != null, () -> "timed out waiting for nvim; its last line is: "
                    + (screen.rows() == 20 ? lastLine() : ""));
            screen.apply(params);
        }
    }

    private Highlight at(int row, int col) {
        return screen.highlight(screen.highlightId(row, col));
    }

    @Test
    void syntaxIsHighlighted() throws Exception {
        // Columns in: |    String s = "text"; // note|
        await(() -> screen.rows() == 20 && screen.text(1, 15).equals("\"")
                && screen.highlightId(1, 15) != 0);
        Highlight string = at(1, 16);
        Highlight comment = at(1, 26);
        Highlight plain = at(1, 11);
        assertNotEquals(plain, string);
        assertNotEquals(plain, comment);
        assertNotEquals(string.foreground(), comment.foreground());
    }

    @Test
    void tabsAreReported() throws Exception {
        nvim.request("nvim_command", "tabnew").get(10, TimeUnit.SECONDS);
        await(() -> screen.tabs().size() == 2);
        assertEquals(screen.tabs().get(1).handle(), screen.currentTab());

        long first = screen.tabs().get(0).handle();
        nvim.request("nvim_set_current_tabpage", first).get(10, TimeUnit.SECONDS);
        await(() -> screen.currentTab() == first);
    }

    private void input(String keys) throws Exception {
        nvim.request("nvim_input", keys).get(10, TimeUnit.SECONDS);
    }

    private String lastLine() {
        StringBuilder line = new StringBuilder();
        for (int col = 0; col < screen.cols(); col++) {
            line.append(screen.text(19, col));
        }
        return line.toString().strip();
    }

    private void awaitCommandLine(String expected) throws InterruptedException {
        await(() -> screen.rows() == 20 && lastLine().equals(expected));
    }

    @Test
    void arrowsMoveThroughCommandLineCompletions() throws Exception {
        for (String name : List.of("a", "b", "c")) {
            Files.createDirectories(dir.resolve("d/" + name + "/inside"));
        }
        nvim.request("nvim_set_current_dir", dir.resolve("d").toString())
                .get(10, TimeUnit.SECONDS);
        input(":e <Tab>");
        awaitCommandLine(":e a/");
        input("<Down>");
        awaitCommandLine(":e b/");
        input("<Down>");
        awaitCommandLine(":e c/");
        input("<Up>");
        awaitCommandLine(":e b/");
    }

    @Test
    void arrowsMoveInAndOutOfDirectories() throws Exception {
        Files.createDirectories(dir.resolve("d/a/inner"));
        Files.createDirectories(dir.resolve("d/b/inner"));
        Files.writeString(dir.resolve("d/b/inner/one.txt"), "");
        Files.writeString(dir.resolve("d/b/inner/two.txt"), "");
        nvim.request("nvim_set_current_dir", dir.resolve("d").toString())
                .get(10, TimeUnit.SECONDS);
        input(":e <Tab><Down>");
        awaitCommandLine(":e b/");
        input("<Right>");
        awaitCommandLine(":e b/inner/");
        input("<Right>");
        awaitCommandLine(":e b/inner/one.txt");
        input("<Right>"); // Not a directory: nothing happens, and the menu stays open.
        input("<Down>");
        awaitCommandLine(":e b/inner/two.txt");
        input("<Left>");
        awaitCommandLine(":e b/inner/");
        input("<Left>");
        awaitCommandLine(":e a/");
    }

    @Test
    void plainCursorKeysStillEditTheCommandLine() throws Exception {
        input(":e b/<Left><Left>a<Right>c");
        awaitCommandLine(":e abc/");
    }

    @Test
    void userConfigCanOverrideTheArrows() throws Exception {
        nvim.close();
        redraws.clear();
        nvim = new NvimRpc(List.of("--clean", "-n", "-c", "cnoremap <Down> mine"),
                (method, params) -> redraws.add(params), () -> {});
        nvim.request("nvim_ui_attach", 80, 20,
                Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                .get(10, TimeUnit.SECONDS);
        input(":<Down>");
        awaitCommandLine(":mine");
    }

    @Test
    void sidewaysArrowsAreSafeInOtherCompletions() throws Exception {
        input(":let g:x = 1<CR>:colorscheme <Tab>");
        awaitCommandLine(":colorscheme blue");
        input("<Right>");
        awaitCommandLine(":colorscheme catppuccin");
        input("<Left>");
        awaitCommandLine(":colorscheme blue");
    }

    @Test
    void arrowsStillBrowseCommandLineHistory() throws Exception {
        input(":let g:x = 1<CR>:<Up>");
        awaitCommandLine(":let g:x = 1");
        input("<Down>");
        awaitCommandLine(":");
    }

    private Object theme(Object... args) throws Exception {
        return nvim.request("nvim_exec_lua", NvimRpc.script("theme.lua"), List.of(args))
                .get(10, TimeUnit.SECONDS);
    }

    private void restartWithTheme(String theme) throws Exception {
        nvim.close();
        redraws.clear();
        nvim = new NvimRpc(List.of("--clean", "-n", "--cmd", "set background=dark",
                "-c", "colorscheme habamax"), (method, params) -> redraws.add(params), () -> {});
        theme("start", theme);
        nvim.request("nvim_ui_attach", 80, 20,
                Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                .get(10, TimeUnit.SECONDS);
    }

    @Test
    void chosenThemeReplacesTheConfigsOwn() throws Exception {
        restartWithTheme("blue");
        Map<?, ?> themes = (Map<?, ?>) theme("list");
        assertEquals(Map.of("name", "blue", "background", "dark"), themes.get("current"));
        assertEquals(Map.of("name", "habamax", "background", "dark"), themes.get("config"));
        assertTrue(((List<?>) themes.get("names")).containsAll(List.of("blue", "default")));
    }

    @Test
    void withoutAChosenThemeTheConfigsOwnIsKept() throws Exception {
        restartWithTheme("");
        Map<?, ?> themes = (Map<?, ?>) theme("list");
        assertEquals("habamax", ((Map<?, ?>) themes.get("current")).get("name"));
    }

    @Test
    void everyThemeCanBeUndone() throws Exception {
        for (Object name : (List<?>) ((Map<?, ?>) theme("list")).get("names")) {
            theme("apply", name, "dark");
            theme("apply", "default", "dark");
            assertEquals(Map.of("name", "default", "background", "dark"),
                    ((Map<?, ?>) theme("list")).get("current"), "after " + name);
        }
    }

    private Object run(String script, Object... args) throws Exception {
        return nvim.request("nvim_exec_lua", NvimRpc.script(script), List.of(args))
                .get(10, TimeUnit.SECONDS);
    }

    private void restartWithFont(String font) throws Exception {
        nvim.close();
        redraws.clear();
        nvim = new NvimRpc(List.of("--clean", "-n", "-c", "set guifont=Config\\ Font:h9"),
                (method, params) -> redraws.add(params), () -> {});
        run("font.lua", "start", font);
        nvim.request("nvim_ui_attach", 80, 20,
                Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                .get(10, TimeUnit.SECONDS);
    }

    @Test
    void chosenFontReplacesTheConfigsOwn() throws Exception {
        restartWithFont("My Font:h12.5");
        await(() -> screen.guiFont().equals("My Font:h12.5"));
        assertEquals(Map.of("current", "My Font:h12.5", "config", "Config Font:h9"),
                run("font.lua", "get"));
        run("font.lua", "apply", "");
        await(() -> screen.guiFont().isEmpty());
    }

    @Test
    void withoutAChosenFontTheConfigsOwnIsKept() throws Exception {
        restartWithFont("");
        await(() -> screen.guiFont().equals("Config Font:h9"));
    }

    @Test
    void configFileOpensInItsOwnTab() throws Exception {
        String config = dir.resolve("my init.lua").toString();
        nvim.request("nvim_call_function", "setenv", List.of("MYVIMRC", config))
                .get(10, TimeUnit.SECONDS);
        assertEquals(config, run("config_file.lua"));
        run("open_files.lua", List.of(config));
        await(() -> screen.tabs().size() == 2);
        assertEquals(config, nvim.request("nvim_buf_get_name", 0).get(10, TimeUnit.SECONDS));
    }

    @Test
    void currentFileIsReported() throws Exception {
        BlockingQueue<List<?>> files = new LinkedBlockingQueue<>();
        nvim.close();
        String first = dir.resolve("Hello.java").toString();
        String second = dir.resolve("other file.txt").toString();
        nvim = new NvimRpc(List.of("--clean", "-n", first), (method, params) -> {
            if (method.equals("nvimg_file")) {
                files.add(params);
            }
        }, () -> {});
        run("current_file.lua");
        nvim.request("nvim_ui_attach", 80, 20,
                Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                .get(10, TimeUnit.SECONDS);
        awaitFile(files, first);
        run("open_files.lua", List.of(second));
        awaitFile(files, second);
        nvim.request("nvim_command", "help").get(10, TimeUnit.SECONDS);
        awaitFile(files, "");
        nvim.request("nvim_command", "quit").get(10, TimeUnit.SECONDS);
        awaitFile(files, second);
        nvim.request("nvim_command", "tabprevious").get(10, TimeUnit.SECONDS);
        awaitFile(files, first);
        nvim.request("nvim_command", "terminal").get(10, TimeUnit.SECONDS);
        awaitFile(files, "");
    }

    private static void awaitFile(BlockingQueue<List<?>> files, String expected) throws Exception {
        for (List<?> params; ; ) {
            params = files.poll(10, TimeUnit.SECONDS);
            assertTrue(params != null, "timed out waiting for '" + expected + "' to be current");
            if (params.get(0).equals(expected)) {
                return;
            }
        }
    }

    @Test
    void fontNamesSuitGuifont() {
        assertEquals("Fira Code:h12", FontDialog.guiFont("Fira Code", 12));
        assertEquals("Fira Code:h11.25", FontDialog.guiFont("Fira Code", 11.25));
    }

    @Test
    void aboutHasNvimsDetails() throws Exception {
        Map<?, ?> info = (Map<?, ?>) nvim.request(
                "nvim_exec_lua", NvimRpc.script("about.lua"), List.of()).get(10, TimeUnit.SECONDS);
        assertTrue(((String) info.get("version")).matches("\\d+\\.\\d+.*"));
        assertTrue(Files.isExecutable(Path.of((String) info.get("path"))));
        assertEquals("None loaded", info.get("config"));
    }
}
