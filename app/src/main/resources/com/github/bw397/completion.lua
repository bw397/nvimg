-- Arrow keys for the command line's completion menu. Up/Down move through the list, Right goes
-- into a directory and Left goes back out. Without the menu they keep their usual meanings.
-- Runs before the user's config, so that can override these.

local PATH_TYPES = { file = true, dir = true, shellcmd = true }

-- nvim completes a directory's only entry immediately, without opening the menu. This is the
-- command line as it is after that happens, so that Left can still go back out.
local completed_line

local function expects_path()
  return PATH_TYPES[vim.fn.getcmdcompltype()] ~= nil
end

local function split_path(line)
  local path = vim.fn.matchstr(line, [[\v%(\\.|[^ \\])*$]]) -- From the last unescaped space.
  return line:sub(1, #line - #path), path
end

local function note_if_single(command, path)
  local matches = vim.fn.getcompletion(command .. path, 'cmdline')
  completed_line = #matches == 1 and command .. matches[1] or nil
end

-- The key that starts completion from within a mapping.
local function complete_key()
  if vim.o.wildcharm == 0 then
    vim.o.wildcharm = 26 -- <C-z>
  end
  return vim.fn.nr2char(vim.o.wildcharm)
end

local function at_end()
  return vim.fn.getcmdpos() > #vim.fn.getcmdline()
end

local function right()
  local line = vim.fn.getcmdline()
  local menu = vim.fn.wildmenumode() == 1
  if not expects_path() or not (menu or at_end()) then
    return '<Right>'
  end
  if line:sub(-1) ~= '/' then
    return menu and '' or '<Right>' -- A file: there is nowhere to go.
  end
  note_if_single(split_path(line))
  return menu and '<Down>' or complete_key()
end

local function left()
  local line = vim.fn.getcmdline()
  local menu = vim.fn.wildmenumode() == 1
  if not expects_path() or not (menu or (at_end() and line == completed_line)) then
    return '<Left>'
  end
  -- The listing on show is of the directory containing `path`; go to the one above that.
  local command, path = split_path(line)
  local parent = path:match('^(.*/)[^/]+/[^/]+/?$')
    or (path:match('^[^/]+/[^/]+/?$') and '')
    or (path:match('^[/~]') and path:match('^~?/'))
    or '../'
  note_if_single(command, parent)
  if menu then
    return '<Up>'
  end
  return ('<BS>'):rep(vim.fn.strchars(path)) .. parent .. complete_key()
end

local function map(key, fn, desc)
  vim.keymap.set('c', key, fn, { expr = true, desc = desc })
end

map('<Down>', function()
  return vim.fn.wildmenumode() == 1 and '<C-n>' or '<Down>'
end, 'Next completion')
map('<Up>', function()
  return vim.fn.wildmenumode() == 1 and '<C-p>' or '<Up>'
end, 'Previous completion')
map('<Right>', right, 'Into directory')
map('<Left>', left, 'Out of directory')
