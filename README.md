# nvimg

A simple graphical window for [Neovim](https://neovim.io), with clickable tabs. It runs your real
Neovim, so your config, plugins and colorscheme all work as they do in a terminal.

![Three files open in tabs, with syntax highlighting](docs/screenshots/tabs.png)

## Features

- **Real tabs.** The tab bar shows Neovim's own tab pages. Click to switch, **×** to close, **+** for
  a new one, or use `:tabnew` and `gt` as usual.
- **Neovim's highlighting.** Syntax, Tree-sitter, language server diagnostics and colorschemes. The
  tab bar takes its colours from your colorscheme.
- **One window.** Running `nvimg` again opens files in the window you already have.
- **Remembers its place.** The window reopens where you left it, at the same size.

Splits and light themes work too:

![Two files side by side in a light theme](docs/screenshots/splits.png)

## Install

You need:

- Neovim on your `PATH` (developed with 0.12)
- Java 21 or later to run it; Gradle downloads a JDK to build with if it needs one

Build it, then link it into a directory on your `PATH`:

```sh
./gradlew installDist
ln -s "$PWD/app/build/install/nvimg/bin/nvimg" ~/.local/bin/nvimg
```

It has been tested on Linux. macOS and Windows builds should work but are untried.

## Use

```sh
nvimg                     # open a window, or bring the current one to the front
nvimg one.txt two.txt     # open each file in a tab
nvimg -d old.txt new.txt  # any nvim option works, in a window of its own
```

If a file is already open, nvimg switches to it.

### Use as your Git editor

Give it any option, such as `-p`, so that it gets its own window and Git waits for you to close it:

```sh
git config --global core.editor "nvimg -p"
```

### Keys

Keys go straight to Neovim, apart from these:

| Key | Action |
|---|---|
| <kbd>Ctrl</kbd>+<kbd>Shift</kbd>+<kbd>V</kbd> | Paste from the system clipboard |
| <kbd>↓</kbd> <kbd>↑</kbd> in the completion menu | Next or previous item |
| <kbd>→</kbd> <kbd>←</kbd> in the completion menu | Into a directory, or back out |

The completion menu is the one you get by pressing <kbd>Tab</kbd> on the command line. Your own
mappings override these arrow keys.

![Choosing a file from the command line's completion menu](docs/screenshots/completion.png)

### Menu

The **☰** button at the end of the tab bar has:

- **Theme…** Choose a colorscheme, previewing each as you select it. nvimg remembers your choice and
  uses it in place of the one in your Neovim config; pick **From Neovim config** to go back.
- **Font…** Choose a font and size in the same way.
- **Edit Neovim settings.** Opens your Neovim config file in a tab.
- **About nvimg.** Versions, and where Neovim, its config file and nvimg's own settings are.
- **Quit.** Asks first if you have unsaved changes.

### Settings

Set these in your Neovim config (`init.lua`):

```lua
vim.o.guifont = "Source Code Pro:h12"
vim.cmd.colorscheme("unokai")
```

## Known limits

- Dead keys and input methods (for example, for Chinese or Japanese) don't work.
- <kbd>Ctrl</kbd> or <kbd>Alt</kbd> with shifted punctuation assumes a US keyboard layout.

## Development

```sh
./gradlew build                     # compile and test
./gradlew run --args="path/to/file"
```

### Release

Set `version` in `gradle.properties`, commit and push to `main`, then:

```sh
export JRELEASER_GITHUB_TOKEN=...   # a token with write access to this repository's contents
./gradlew jreleaserRelease --dryrun # rehearse
./gradlew jreleaserRelease
```

This runs the tests, tags the commit and uploads archives for the platform you run it on to
[GitHub releases](https://github.com/bw397/nvimg/releases).

[CLAUDE.md](CLAUDE.md) describes how the code fits together.

## License

[MIT](LICENSE)
