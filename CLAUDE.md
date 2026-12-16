# nvimg

JavaFX GUI that runs `nvim --embed` and draws its screen. Java 21, Gradle (Kotlin DSL). Keep the GUI
simple: a window, a tab bar, a file explorer and nvim's grid. See README.md for user-facing behaviour.

## Commands

```sh
./gradlew build                         # compile + all tests
./gradlew test --tests '*ScreenTest'    # one test class
./gradlew run --args="file"             # run from source
./gradlew installDist                   # refresh app/build/install/nvimg, which the user's `nvimg` links to
```

Run `installDist` after a change, or the user's installed `nvimg` stays old.

## Architecture

nvim owns all state: text, highlighting, tabs, modes. The GUI draws what nvim reports and sends input;
it never changes its own display first. A tab click, for example, asks nvim to switch, and the bar
updates when nvim's `tabline_update` event arrives.

Flow: nvim stdout → `NvimRpc` (reader thread) → queue → `NvimgApplication.applyRedraws` (FX thread) →
`Screen` → `GridView` paints dirty rows on the next pulse after a `flush`.

In `app/src/main/java/com/github/bw397/`:

| File | Role |
|---|---|
| `App` | Entry point; hands over to a running instance or starts JavaFX |
| `SingleInstance` | File lock + Unix socket, per `DISPLAY`, in `$XDG_RUNTIME_DIR` |
| `NvimgApplication` | Main window; wires everything; keyboard and mouse |
| `NvimRpc` | nvim process and msgpack-RPC |
| `NvimBinary` | Which nvim to run: the system's, or a managed one that nvimg installed |
| `GitHubRelease` | Lists a repository's releases, downloads and unpacks them |
| `NvimRelease` | Which Neovim releases to use; installs them as managed nvims |
| `NvimDialog` | Chooses which nvim to run; opens by itself if there's no nvim, or it's too old |
| `Updates`, `NvimgDialog` | Installs other versions of nvimg itself |
| `VersionPicker` | The list of versions in both of those dialogs |
| `Background` | Runs slow work off the FX thread, for dialogs |
| `Proxies` | Which HTTP proxy to use for downloads |
| `Certificates` | Trusts the system's certificates for downloads as well as Java's (for proxies that inspect HTTPS): Windows' and the Mac's stores, or on Linux `SSL_CERT_FILE` or the distribution's bundle |
| `Screen`, `Highlight` | Model of nvim's UI events; no JavaFX, so unit-testable |
| `GridView` | Draws the grid on a `Canvas` |
| `TabBar` | Tab bar |
| `FileExplorer`, `FileItem` | File tree on the left; its selection follows nvim's current file; a filter per tab, of Git's index or else of a search to a chosen depth |
| `Git` | Asks Git which files it ignores, for the explorer to hide, and which are in its index, for the filter |
| `ChooserDialog` | Base of `ThemeDialog` and `FontDialog`: live preview; remembers the choice in `java.util.prefs` |
| `DiffWindow` | Coloured diff, from a tab's right-click menu |
| `AboutDialog` | Versions and paths |
| `Keys` | JavaFX key events → nvim key notation |
| `WindowState` | Saves and restores window position and explorer width (`java.util.prefs`) |

In `app/src/main/resources/com/github/bw397/`: `completion.lua` (command-line arrow keys),
`open_files.lua` (files from a later launch or the explorer), `current_file.lua` (tells the explorer
the current file), `theme.lua`, `font.lua` and `about.lua` (for the
dialogs), `config_file.lua`, `save_session.lua`,
`modified_tabs.lua` and `close.lua` (for the tab bar and Ctrl-W), `keys.lua` (Ctrl-S, W and Q, or Command on a Mac), `diff.lua`,
`version.properties` (filled in by Gradle), `nvimg.css`. In `app/src/scripts/`: additions to Gradle's
start scripts (`update.sh`, `update.bat`, `detach.sh`).

## Constraints and gotchas

- **nvimg versions:** one that the user picks goes in its own directory, and the start script of the
  original runs it instead. `app/src/scripts/update.sh` and `.bat` are added to Gradle's start scripts
  to do so; they and `Updates.directory()` must agree on where. Every release must support
  `--nvimg-version`, or nvimg will refuse to install it. This applies to a source build too: if it seems
  to be ignoring changes, see whether there's a `~/.local/share/nvimg/app/current`.
- **Threads:** `Screen` and all JavaFX objects are FX-thread only. `NvimRpc` callbacks, and request
  futures, complete on the reader thread. Never block the FX thread waiting for nvim.
- **Startup order:** nvim loads the user's config only after `nvim_ui_attach`. `completion.lua` and
  `keys.lua` are sent before that so the user's config can override them. Keep it that way for any default mapping. The
  theme and font chosen in the GUI are different: `theme.lua` and `font.lua` apply them on `VimEnter`,
  over the config's own.
- **Managed nvim:** each version has its own directory, as a running nvim still reads its runtime files
  after another is installed. Our Lua must work on every version offered (`NvimRelease.OLDEST` on).
- **Switching nvim** replaces `NvimgApplication.nvim` while the window stays open, so don't keep a
  reference to it. The tabs go across in a session file (`save_session.lua`).
- **nvim may be blocked** at a prompt, so a request can go unanswered indefinitely. `nvim_input` still
  works then.
- **Start script detaches:** `app/src/scripts/detach.sh` replaces the Unix start script's final
  `exec`, running Java in the background in its own session (`setsid`) so `nvimg` returns at once.
  It stays in the foreground for `--nvimg-version` or with `NVIMG_FOREGROUND` set (as a Git editor
  needs). The Windows script is unchanged.
- **No `org.openjfx.javafxplugin`:** 0.1.0 breaks with the configuration cache, which is on.
  `app/build.gradle.kts` picks the platform jars itself.
- **No `module-info.java`:** msgpack-core isn't a module. Only JavaFX goes on the module path; that is
  what silences "Unsupported JavaFX configuration". Both `run` and `startScripts` set it up.
- **Window placement:** GNOME's mutter shifts a new window by its title bar height, so `WindowState`
  corrects it after showing. Without that the window creeps down on every launch. Maximize only after
  placement, or the un-maximized size is lost.
- **Colours:** the CSS derives from `-fx-base`, which is set to nvim's background colour. Don't
  hard-code colours.
- **Cell geometry:** snap fills to device pixels; only ASCII is drawn as runs, anything else cell by
  cell, so fallback fonts can't push text off the grid.

## Testing

`NvimIntegrationTest` drives a real `nvim --clean` (skipped if nvim isn't installed). Prefer it for
anything involving nvim's behaviour, which is often not what the docs suggest.

For GUI changes, run the app and look at a screenshot:

```sh
xvfb-run -a -s "-screen 0 1280x900x24" bash -c '
  export JAVA_OPTS=-Djava.util.prefs.userRoot=/some/scratch/dir XDG_DATA_HOME=/some/scratch/data NVIMG_FOREGROUND=1
  app/build/install/nvimg/bin/nvimg -n --clean --listen /some/scratch/s.sock FILE &
  sleep 4; import -window root shot.png
  nvim --server /some/scratch/s.sock --remote-expr "timer_start(50,{->execute(\"qall!\")})"; wait'
```

- Set `java.util.prefs.userRoot` and `XDG_DATA_HOME`, or the test runs any nvimg version the user has installed, and overwrites the user's saved window position, theme and font.
- Don't run it on the user's own display (`:0`): file-only launches would open in their window.
- To click or type, run a small `java.awt.Robot` program inside `xvfb-run` (there's no `xdotool`). Start
  `xvfb-run` with `env -u WAYLAND_DISPLAY XDG_SESSION_TYPE=x11`, or Robot goes for the user's Wayland
  desktop instead of Xvfb: it hangs, and may ask them for permission.
- Xvfb has no window manager. For placement or focus, test under headless mutter:
  `dbus-run-session -- mutter --headless --wayland --wayland-display wl-test --virtual-monitor 1920x1080 -- CMD`

README screenshots are in `docs/screenshots/`. Take them with `--clean` so no personal config or paths
show, and retake them when the UI visibly changes.
