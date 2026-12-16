# nvimg

A simple graphical window for [Neovim](https://neovim.io), with clickable tabs and a file explorer. It
runs your real Neovim, so your config, plugins and colorscheme all work as they do in a terminal.

![Three files open in tabs, with a file explorer and syntax highlighting](docs/screenshots/tabs.png)

## Features

- **Real tabs.** The tab bar shows Neovim's own tab pages. Click to switch, **×** to close, **+** for
  a new one, or use `:tabnew` and `gt` as usual. A **●** marks a tab with unsaved changes. **×** closes the
  tab's files as well, asking first if any are unsaved.
- **Diffs.** Right-click a tab to compare it with the saved file, or with the last Git commit, and then
  save your changes or discard them.
- **File explorer.** Shows where the current file is in its Git repository, or in your home directory
  if it isn't in one. Double-click a file to open it in a tab. Drag the edge to change the width.
  Point at a directory for buttons that expand or collapse everything under it.
  In a Git repository, files that Git ignores are hidden, as is `.git`; untick
  **Hide gitignored files** at the bottom to show them. Elsewhere, files and directories whose names
  start with a dot are hidden; untick **Hide dot files** to show those.
  Type in the box at the top to find files by name; the directories they're in open by themselves.
  In a Git repository it looks in Git's index. Elsewhere it searches the directories themselves, as
  many levels deep as the number beside the box says (2 to begin with), and leaves out dot files
  while they're hidden. **Enter** goes back to Neovim, and **Esc** clears the filter too. Each tab
  keeps its own filter.
- **Neovim's highlighting.** Syntax, Tree-sitter, language server diagnostics and colorschemes. The
  tab bar and explorer take their colours from your colorscheme.
- **One window.** Running `nvimg` again opens files in the window you already have.
- **Remembers its place.** The window reopens where you left it, at the same size, with the explorer as
  wide as you made it.

Splits and light themes work too:

![Two files side by side in a light theme](docs/screenshots/splits.png)

## Install

You need:

- Neovim 0.10.4 or later on your `PATH`; if it's missing or too old, nvimg offers to install it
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

If a file is already open, nvimg switches to it. The command returns straight away, leaving the
window open; set `NVIMG_FOREGROUND` to make it wait until the window closes instead.

### Use as your Git editor

Set `NVIMG_FOREGROUND` and give it any option, such as `-p`, so that it gets its own window and Git
waits for you to close it:

```sh
git config --global core.editor "NVIMG_FOREGROUND=1 nvimg -p"
```

### Keys

Keys go straight to Neovim, apart from these:

| Key | Action |
|---|---|
| <kbd>Ctrl</kbd>+<kbd>Shift</kbd>+<kbd>V</kbd> | Paste from the system clipboard |
| <kbd>Ctrl</kbd>+<kbd>S</kbd> | Save |
| <kbd>Ctrl</kbd>+<kbd>W</kbd> | Close the current split, or the tab if it has only one |
| <kbd>Ctrl</kbd>+<kbd>Q</kbd> | Quit |
| <kbd>↓</kbd> <kbd>↑</kbd> in the completion menu | Next or previous item |
| <kbd>→</kbd> <kbd>←</kbd> in the completion menu | Into a directory, or back out |

The completion menu is the one you get by pressing <kbd>Tab</kbd> on the command line. Your own
mappings override all of these except paste.

On a Mac, use <kbd>⌘</kbd> instead of <kbd>Ctrl</kbd> for these (and <kbd>⌘</kbd>+<kbd>V</kbd> to
paste). Ctrl keys all go to Neovim there.

Ctrl+S, Ctrl+W and Ctrl+Q don't apply in a terminal or on the command line. Ctrl+W replaces Neovim's
window commands, such as `Ctrl-W h`: use `:wincmd h` instead, or get them back by putting
`vim.keymap.del({ "n", "x", "s", "i" }, "<C-w>")` in your config.

![Choosing a file from the command line's completion menu](docs/screenshots/completion.png)

### Menu

The **☰** button at the end of the tab bar has:

- **Theme…** Choose a colorscheme, previewing each as you select it. nvimg remembers your choice and
  uses it in place of the one in your Neovim config; pick **From Neovim config** to go back.
- **Font…** Choose a font and size in the same way.
- **Neovim version…** Use the Neovim on your `PATH` or one that nvimg installs from
  [Neovim's releases](https://github.com/neovim/neovim/releases), which you can upgrade or downgrade.
  It switches at once, reopening your tabs, and asks first if you have unsaved changes.
  Downloads use your desktop's proxy settings, or `https_proxy` and `no_proxy` if set.
- **nvimg version…** Upgrade or downgrade nvimg itself to one of its
  [releases](https://github.com/bw397/nvimg/releases), from the next time you start it.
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

Put a GitHub token with write access to this repository's contents in
`~/.jreleaser/config.properties`, as `JRELEASER_GITHUB_TOKEN=...`. Then, with everything committed on
`main`:

```sh
./release.sh 0.2.0
```

This sets the version, runs the tests, commits, pushes, tags the commit and uploads archives for Linux,
macOS and Windows to [GitHub releases](https://github.com/bw397/nvimg/releases). With no version, it
prints the current one.

[CLAUDE.md](CLAUDE.md) describes how the code fits together.

## License

[MIT](LICENSE)
