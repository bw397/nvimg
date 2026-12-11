package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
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
            nvim = new NvimRpc(NvimBinary.SYSTEM, List.of("--clean", "-n", file.toString()),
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

    /** As the window does: asks which tabs are modified whenever nvim reports its tabs. */
    private void awaitModifiedTabs(Object... expected) throws Exception {
        List<?> modified = null;
        while (!List.of(expected).equals(modified)) {
            await(screen::takeTabsUpdated);
            modified = (List<?>) run("modified_tabs.lua");
        }
    }

    @Test
    void modifiedTabsAreReported() throws Exception {
        awaitModifiedTabs();
        long first = screen.currentTab();
        input("ix");
        awaitModifiedTabs(first);
        input("<Esc>:tabnew<CR>");
        await(() -> screen.tabs().size() == 2);
        long second = screen.currentTab();
        input("iy");
        awaitModifiedTabs(first, second);
        input("<Esc>:1tabdo write<CR>:2tabnext<CR>");
        awaitModifiedTabs(second);
        // From another tab, and by undoing.
        nvim.request("nvim_command", "call setbufline(1, 1, 'z')").get(10, TimeUnit.SECONDS);
        awaitModifiedTabs(first, second);
        input("u");
        awaitModifiedTabs(first);
        // Asking mustn't itself lead nvim to report its tabs, or it would never stop. Other
        // things may, such as a language server, so it needn't be quiet every time.
        boolean quiet = false;
        for (int i = 0; i < 10 && !quiet; i++) {
            run("modified_tabs.lua");
            Thread.sleep(200);
            screen.takeTabsUpdated();
            run("modified_tabs.lua");
            Thread.sleep(200);
            for (List<?> params; (params = redraws.poll()) != null; ) {
                screen.apply(params);
            }
            quiet = !screen.takeTabsUpdated();
        }
        assertTrue(quiet);
    }

    private Object eval(String expression) throws Exception {
        return nvim.request("nvim_eval", expression).get(10, TimeUnit.SECONDS);
    }

    /** Opens a.txt in a second tab, changes it, and has it closed. Returns the file. */
    private Path closeChangedTab() throws Exception {
        Path file = dir.resolve("a.txt");
        run("open_files.lua", List.of(file.toString()));
        await(() -> screen.tabs().size() == 2);
        nvim.request("nvim_command", "call setline(1, 'x') | tabfirst").get(10, TimeUnit.SECONDS);
        nvim.request("nvim_exec_lua", NvimRpc.script("close.lua"),
                List.of(screen.tabs().get(1).handle())); // Waits for an answer.
        await(() -> lastLine().startsWith("[Y]es"));
        return file;
    }

    @Test
    void closingATabClosesItsBuffers() throws Exception {
        for (String name : List.of("a.txt", "b.txt")) {
            run("open_files.lua", List.of(dir.resolve(name).toString()));
        }
        nvim.request("nvim_command", "split c.txt | split").get(10, TimeUnit.SECONDS);
        nvim.request("nvim_command", "exe 'edit' fnameescape('" + dir.resolve("Hello.java") + "')")
                .get(10, TimeUnit.SECONDS);
        await(() -> screen.tabs().size() == 3);
        run("close.lua", screen.tabs().get(2).handle());
        await(() -> screen.tabs().size() == 2);
        assertEquals(0L, eval("buflisted('" + dir.resolve("b.txt") + "')"));
        assertEquals(0L, eval("buflisted('c.txt')"));
        assertEquals(1L, eval("buflisted('" + dir.resolve("a.txt") + "')"));
        // This one is in the first tab too.
        assertEquals(1L, eval("bufloaded('" + dir.resolve("Hello.java") + "')"));
    }

    @Test
    void closingATabCanSaveChanges() throws Exception {
        Path file = closeChangedTab();
        input("y");
        await(() -> screen.tabs().size() == 1);
        assertEquals("x\n", Files.readString(file));
        assertEquals(0L, eval("buflisted('" + file + "')"));
    }

    @Test
    void closingATabCanDiscardChanges() throws Exception {
        Path file = closeChangedTab();
        input("n");
        await(() -> screen.tabs().size() == 1);
        assertFalse(Files.exists(file));
        assertEquals(0L, eval("buflisted('" + file + "')"));
    }

    @Test
    void closingATabCanBeCancelled() throws Exception {
        Path file = closeChangedTab();
        input("c");
        await(() -> !lastLine().startsWith("[Y]es"));
        assertEquals(2L, eval("tabpagenr('$')"));
        assertEquals("x", eval("getbufline('" + file + "', 1)[0]"));
    }

    @Test
    void closingATabThatCannotBeSavedLeavesIt() throws Exception {
        nvim.request("nvim_command", "tabnew | call setline(1, 'x')").get(10, TimeUnit.SECONDS);
        await(() -> screen.tabs().size() == 2);
        var closing = nvim.request("nvim_exec_lua", NvimRpc.script("close.lua"),
                List.of(screen.currentTab()));
        await(() -> lastLine().startsWith("[Y]es"));
        input("y"); // It has no name to save it as.
        ExecutionException e = assertThrows(ExecutionException.class,
                () -> closing.get(10, TimeUnit.SECONDS));
        assertTrue(e.getMessage().contains("E32"), e.getMessage());
        assertEquals(2L, eval("tabpagenr('$')"));
        assertEquals("x", eval("getline(1)"));
    }

    private Map<?, ?> diff(String against) throws Exception {
        return (Map<?, ?>) run("diff.lua", 0, against);
    }

    private void git(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.name=x",
                "-c", "user.email=x", "-c", "commit.gpgsign=false", "-c", "core.autocrlf=false"));
        command.addAll(List.of(args));
        NvimBinary.run(new ProcessBuilder(command).directory(dir.toFile()));
    }

    @Test
    void diffsToSaved() throws Exception {
        assertEquals("No unsaved changes.", diff("saved").get("message"));
        nvim.request("nvim_command", "call setline(2, '++new') | normal! Gdd")
                .get(10, TimeUnit.SECONDS);
        assertEquals(List.of("--- Hello.java (saved)", "+++ Hello.java (in nvimg)", "@@ -1,3 +1,2 @@",
                " public class Hello {", "-    String s = \"text\"; // note", "-}", "+++new"),
                diff("saved").get("lines"));
        assertTrue(((String) ((Map<?, ?>) diff("saved").get("colors")).get("added"))
                .matches("#[0-9a-f]{6}"));

        nvim.request("nvim_command", "enew!").get(10, TimeUnit.SECONDS);
        assertEquals("This has not been saved to a file yet.", diff("saved").get("message"));
        nvim.request("nvim_command", "file new.txt | call setline(1, 'x')").get(10, TimeUnit.SECONDS);
        assertEquals(List.of("--- /dev/null", "+++ new.txt (in nvimg)", "@@ -0,0 +1 @@", "+x"),
                diff("saved").get("lines"));
    }

    @Test
    void unchangedFilesHaveNoDiffWhateverTheirFormat() throws Exception {
        Map<String, byte[]> files = Map.of(
                "dos", "a\r\nb\r\n".getBytes(),
                "noeol", "a\nb".getBytes(),
                "bom", new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a', '\n'},
                "latin1", new byte[] {'c', 'a', 'f', (byte) 0xE9, '\n'},
                "empty", new byte[0]);
        for (var file : files.entrySet()) {
            Path path = Files.write(dir.resolve(file.getKey()), file.getValue());
            nvim.request("nvim_command", "edit " + path).get(10, TimeUnit.SECONDS);
            assertEquals("No unsaved changes.", diff("saved").get("message"), file.getKey());
        }
    }

    @Test
    void gitDiffs() throws Exception {
        assertEquals("Hello.java is not in a Git repository.", diff("git").get("message"));
        git("init", "-q");
        assertEquals("--- /dev/null", ((List<?>) diff("git").get("lines")).getFirst());
        git("add", ".");
        git("commit", "-qm", "x");
        assertEquals("No changes since the last commit.", diff("git").get("message"));
        nvim.request("nvim_command", "call setline(3, '};')").get(10, TimeUnit.SECONDS);
        List<String> expected = List.of("--- Hello.java (last commit)", "+++ Hello.java (in nvimg)",
                "@@ -1,3 +1,3 @@", " public class Hello {", "     String s = \"text\"; // note", "-}", "+};");
        assertEquals(expected, diff("git").get("lines"));
        nvim.request("nvim_command", "write").get(10, TimeUnit.SECONDS);
        git("add", ".");
        assertEquals(expected, diff("git").get("lines"));
    }

    private void act(Map<?, ?> diff, String against, String action) throws Exception {
        run("diff.lua", diff.get("buffer"), against, action, diff.get("path"));
    }

    /** With the changed file in a tab other than the current one. */
    private Map<?, ?> diffInOtherTab(String against) throws Exception {
        long tab = (Long) nvim.request("nvim_get_current_tabpage").get(10, TimeUnit.SECONDS);
        nvim.request("nvim_command", "call setline(1, 'changed') | tabnew").get(10, TimeUnit.SECONDS);
        return (Map<?, ?>) run("diff.lua", tab, against);
    }

    @Test
    void diffsCanBeSaved() throws Exception {
        act(diffInOtherTab("saved"), "saved", "save");
        assertTrue(Files.readString(dir.resolve("Hello.java")).startsWith("changed\n"));
        assertEquals(List.of(), run("modified_tabs.lua"));
        assertEquals(2L, eval("tabpagenr()"));
    }

    @Test
    void diffsToSavedCanBeDiscarded() throws Exception {
        act(diffInOtherTab("saved"), "saved", "discard");
        assertEquals(List.of(), run("modified_tabs.lua"));
        assertEquals(2L, eval("tabpagenr()"));
        nvim.request("nvim_command", "tabclose").get(10, TimeUnit.SECONDS);
        assertEquals("public class Hello {", eval("getline(1)"));
        nvim.request("nvim_command", "silent undo").get(10, TimeUnit.SECONDS);
        assertEquals("changed", eval("getline(1)"));
    }

    @Test
    void gitDiffsCanBeDiscarded() throws Exception {
        String original = Files.readString(dir.resolve("Hello.java"));
        git("init", "-q");
        assertEquals(false, diff("git").get("can_discard"));
        assertThrows(ExecutionException.class, () -> act(diff("git"), "git", "discard"));
        git("add", ".");
        git("commit", "-qm", "x");
        act(diffInOtherTab("git"), "git", "discard");
        nvim.request("nvim_command", "tabclose").get(10, TimeUnit.SECONDS);
        assertEquals("No changes since the last commit.", diff("git").get("message"));
        assertEquals(original, Files.readString(dir.resolve("Hello.java")));
    }

    @Test
    void diffsOfClosedFilesAreLeftAlone() throws Exception {
        Map<?, ?> diff = diffInOtherTab("saved");
        ExecutionException e = assertThrows(ExecutionException.class, () -> run("diff.lua",
                diff.get("buffer"), "saved", "save", "/some/other/file"));
        assertTrue(e.getMessage().contains("no longer open"));
        nvim.request("nvim_command", "bwipeout! " + diff.get("buffer")).get(10, TimeUnit.SECONDS);
        assertThrows(ExecutionException.class, () -> act(diff, "saved", "discard"));
    }

    @Test
    void errorsAreSummarised() {
        nvim.notify("nvim_command", "setlocal readonly");
        ExecutionException e = assertThrows(ExecutionException.class,
                () -> act(diffInOtherTab("saved"), "saved", "save"));
        assertEquals("E45: 'readonly' option is set (add ! to override)",
                DiffWindow.summary(e.getCause().getMessage()));
        e = assertThrows(ExecutionException.class,
                () -> run("diff.lua", 99, "saved", "save", "/x"));
        assertEquals("That file is no longer open.", DiffWindow.summary(e.getCause().getMessage()));
    }

    private void restartWithKeys(String... config) throws Exception {
        restartWithModifier("C", config);
    }

    private void restartWithModifier(String modifier, String... config) throws Exception {
        nvim.close();
        redraws.clear();
        List<String> args = new ArrayList<>(NvimgApplication.MAP_KEYS);
        args.addAll(List.of("--clean", "-n"));
        for (String command : config) {
            args.addAll(List.of("-c", command));
        }
        args.add(dir.resolve("Hello.java").toString());
        nvim = new NvimRpc(NvimBinary.SYSTEM, args, (method, params) -> redraws.add(params), () -> {});
        run("keys.lua", NvimRpc.script("close.lua"), modifier);
        nvim.request("nvim_ui_attach", 80, 20,
                Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                .get(10, TimeUnit.SECONDS);
        await(() -> screen.rows() == 20 && !screen.tabs().isEmpty());
    }

    /** Waits for something that nvim doesn't put on screen. */
    private void awaitEval(Object expected, String expression) throws Exception {
        Object actual = null;
        for (int i = 0; i < 100 && !expected.equals(actual); i++) {
            Thread.sleep(50);
            actual = eval(expression);
        }
        assertEquals(expected, actual, expression);
    }

    @Test
    void ctrlSSaves() throws Exception {
        restartWithKeys();
        input("ix<C-s>y");
        awaitEval("xypublic class Hello {", "getline(1)");
        assertEquals("i", eval("mode()"));
        assertTrue(Files.readString(dir.resolve("Hello.java")).startsWith("xpublic"));
        input("<Esc>:enew!<CR>iz<C-s>");
        awaitEval("c", "mode()");
        input(dir.resolve("named.txt") + "<CR>");
        awaitEval("z\n", "join(readfile('" + dir.resolve("named.txt") + "'), '') .. \"\\n\"");
    }

    @Test
    void ctrlWClosesTheWindowThenTheTab() throws Exception {
        restartWithKeys();
        String a = dir.resolve("a.txt").toString();
        nvim.request("nvim_command", "tabnew " + a + " | split | vsplit b.txt")
                .get(10, TimeUnit.SECONDS);
        assertEquals(0L, eval("len(filter(maplist(), 'v:val.lhs =~? \"^<C-W>.\"'))"));
        input("i<C-w>");
        awaitEval(2L, "winnr('$')");
        assertEquals(0L, eval("buflisted('b.txt')"));
        assertEquals("n", eval("mode()"));
        input("<C-w>");
        awaitEval(1L, "winnr('$')");
        assertEquals(1L, eval("buflisted('" + a + "')")); // It's in the other window too.
        assertEquals(2L, eval("tabpagenr('$')"));
        input("ix<C-w>");
        await(() -> lastLine().startsWith("[Y]es"));
        input("c");
        await(() -> !lastLine().startsWith("[Y]es"));
        assertEquals(2L, eval("tabpagenr('$')"));
        input("<C-w>");
        await(() -> lastLine().startsWith("[Y]es"));
        input("n");
        awaitEval(1L, "tabpagenr('$')");
        assertEquals(0L, eval("buflisted('" + a + "')"));
    }

    private void awaitExit() throws Exception {
        for (int i = 0; i < 100 && !nvim.isClosed(); i++) {
            Thread.sleep(50);
        }
        assertTrue(nvim.isClosed());
    }

    @Test
    void ctrlQQuits() throws Exception {
        restartWithKeys();
        input("ix<C-q>");
        await(() -> lastLine().startsWith("[Y]es"));
        input("n");
        awaitExit();
    }

    @Test
    void ctrlWQuitsWhenNothingElseIsLeft() throws Exception {
        restartWithKeys();
        input("<C-w>");
        awaitExit();
    }

    @Test
    void commandKeysOnMacLeaveCtrlToNvim() throws Exception {
        restartWithModifier("D");
        input("ix<D-s>");
        awaitEval("xpublic class Hello {", "readfile('" + dir.resolve("Hello.java") + "')[0]");
        input("<Esc>:split<CR>");
        awaitEval(2L, "winnr('$')");
        input("<C-w>j");
        awaitEval(2L, "winnr()");
        input("<D-w>");
        awaitEval(1L, "winnr('$')");
        for (String key : List.of("s", "w", "q")) {
            assertEquals("", eval("maparg('<C-" + key + ">', 'n')"));
        }
        input("<D-q>");
        awaitExit();
    }

    @Test
    void configCanOverrideKeys() throws Exception {
        restartWithKeys("nnoremap <C-q> :let g:mine = 1<CR>");
        input("<C-q>");
        awaitEval(1L, "get(g:, 'mine')");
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
        nvim = new NvimRpc(NvimBinary.SYSTEM, List.of("--clean", "-n", "-c", "cnoremap <Down> mine"),
                (method, params) -> redraws.add(params), () -> {});
        nvim.request("nvim_ui_attach", 80, 20,
                Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                .get(10, TimeUnit.SECONDS);
        input(":<Down>");
        awaitCommandLine(":mine");
    }

    @Test
    void sidewaysArrowsAreSafeInOtherCompletions() throws Exception {
        // Which there are depends on the version of nvim.
        List<?> names = (List<?>) nvim.request("nvim_call_function", "getcompletion",
                List.of("", "color")).get(10, TimeUnit.SECONDS);
        input(":let g:x = 1<CR>:colorscheme <Tab>");
        awaitCommandLine(":colorscheme " + names.get(0));
        input("<Right>");
        awaitCommandLine(":colorscheme " + names.get(1));
        input("<Left>");
        awaitCommandLine(":colorscheme " + names.get(0));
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
        nvim = new NvimRpc(NvimBinary.SYSTEM, List.of("--clean", "-n", "--cmd", "set background=dark",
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
        nvim = new NvimRpc(NvimBinary.SYSTEM, List.of("--clean", "-n", "-c", "set guifont=Config\\ Font:h9"),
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
        nvim = new NvimRpc(NvimBinary.SYSTEM, List.of("--clean", "-n", first), (method, params) -> {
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
    void sessionBringsBackTabs() throws Exception {
        String other = dir.resolve("other # file.txt").toString();
        run("open_files.lua", List.of(other));
        nvim.request("nvim_command", "write | tabprevious | 2 | split").get(10, TimeUnit.SECONDS);
        String session = dir.resolve("my session.vim").toString();
        run("save_session.lua", session);
        nvim.close();
        redraws.clear();

        nvim = new NvimRpc(NvimBinary.SYSTEM, NvimgApplication.nvimArgs(
                NvimgApplication.argsWithSession(List.of("--clean", "-n"), session)),
                (method, params) -> redraws.add(params), () -> {});
        nvim.request("nvim_ui_attach", 80, 20,
                Map.of("rgb", true, "ext_linegrid", true, "ext_tabline", true))
                .get(10, TimeUnit.SECONDS);
        await(() -> screen.rows() == 20 && screen.tabs().size() == 2);
        assertEquals(List.of("Hello.java", "other # file.txt"),
                screen.tabs().stream().map(tab -> TabBar.label(tab.name())).toList());
        assertEquals(2L, nvim.request("nvim_call_function", "winnr", List.of("$"))
                .get(10, TimeUnit.SECONDS));
        assertEquals(2L, nvim.request("nvim_call_function", "line", List.of("."))
                .get(10, TimeUnit.SECONDS));
    }

    @Test
    void restartKeepsOptionsButNotFiles() {
        assertEquals(List.of("-S", "s"), NvimgApplication.argsWithSession(List.of("a.txt"), "s"));
        assertEquals(List.of("-S", "s", "-n", "a.txt"),
                NvimgApplication.argsWithSession(List.of("-n", "a.txt"), "s"));
        assertEquals(List.of("-d", "a", "b"),
                NvimgApplication.argsWithSession(List.of("-d", "a", "b"), "s"));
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
