-- Compares the text of a tab's current window with the file on disk, or with Git's last commit.
-- Returns the lines of a unified diff, or a message if there isn't one, and the colours for it.
--
-- Given an action, 'save' or 'discard', does that to the changes instead. Then the target is the
-- buffer, and its path is given too, to be sure that it's still the same one.
local target, against, action, expected_path = ...

local buf = target
if not action then
  buf = vim.api.nvim_win_get_buf(vim.api.nvim_tabpage_get_win(target))
elseif not vim.api.nvim_buf_is_loaded(buf) or vim.api.nvim_buf_get_name(buf) ~= expected_path then
  error('That file is no longer open.', 0)
end
local options = vim.bo[buf]
local path = vim.api.nvim_buf_get_name(buf)
local name = vim.fn.fnamemodify(path, ':t')

local function buffer_text()
  local lines = vim.api.nvim_buf_get_lines(buf, 0, -1, false)
  if #lines == 1 and lines[1] == '' then
    return '' -- Empty files have a line too.
  end
  return table.concat(lines, '\n') .. (options.endofline and '\n' or '')
end

-- Does to the bytes of a file what nvim does on reading it.
local function decode(bytes)
  local text = bytes
  local encoding = options.fileencoding
  if encoding ~= '' and encoding ~= 'utf-8' then
    text = vim.iconv(text, encoding, 'utf-8') or text
  end
  text = text:gsub('^\239\187\191', '') -- The byte order mark.
  if options.fileformat == 'dos' then
    text = text:gsub('\r\n', '\n')
  elseif options.fileformat == 'mac' then
    text = text:gsub('\r', '\n')
  end
  return text
end

local function read(file)
  local f, err, code = io.open(file, 'rb')
  if not f then
    return nil, code ~= 2 and err or nil -- 2 is for a file that doesn't exist.
  end
  local bytes = f:read('*a')
  f:close()
  return bytes
end

-- The file's contents as of the last commit, or nil if it isn't in it.
local function read_committed(file)
  file = vim.uv.fs_realpath(file) or file
  local dir = vim.fs.dirname(file)
  local function git(...)
    local ok, result = pcall(function(...)
      return vim.system({ 'git', ... }, { cwd = dir }):wait(10000)
    end, ...)
    return ok and result or { code = -1 }
  end
  if vim.fn.executable('git') == 0 then
    return nil, 'Git is not installed.'
  end
  if vim.trim(git('rev-parse', '--is-inside-work-tree').stdout or '') ~= 'true' then
    return nil, name .. ' is not in a Git repository.'
  end
  -- With --filters it's as it would be on disk.
  local result = git('cat-file', '--filters', 'HEAD:./' .. vim.fs.basename(file))
  return result.code == 0 and result.stdout or nil
end

local function color(...)
  for _, group in ipairs({ ... }) do
    local value = vim.fn.synIDattr(vim.fn.synIDtrans(vim.fn.hlID(group)), 'fg#', 'gui')
    if value:match('^#%x+$') then
      return value
    end
  end
  return ''
end

local function result(values)
  values.buffer = buf
  values.path = path
  values.name = name ~= '' and name or '[No Name]'
  values.colors = {
    added = color('diffAdded', 'Added'),
    removed = color('diffRemoved', 'Removed'),
    hunk = color('diffLine', 'Statement'),
  }
  return values
end

if path == '' or (options.buftype ~= '' and options.buftype ~= 'acwrite') then
  return result({ message = path == '' and 'This has not been saved to a file yet.' or 'This is not a file.' })
end

if action == 'save' then
  vim.api.nvim_buf_call(buf, function()
    vim.cmd('silent write')
  end)
  return
elseif action == 'discard' and against == 'saved' then
  local function reload()
    vim.cmd('silent edit!')
  end
  local win = vim.fn.win_findbuf(buf)[1]
  if win then
    vim.api.nvim_win_call(win, reload)
  else
    vim.api.nvim_buf_call(buf, reload)
  end
  return
end

local reader = against == 'git' and read_committed or read
local bytes, problem = reader(path)
if action == 'discard' then
  -- Only in the buffer, not on disk, so that it can be undone.
  if not bytes then
    error(problem or (name .. ' is not in the last commit.'), 0)
  end
  local lines = vim.split(decode(bytes), '\n', { plain = true })
  if #lines > 1 and lines[#lines] == '' then
    table.remove(lines) -- What's after the last line break.
  end
  vim.api.nvim_buf_set_lines(buf, 0, -1, false, lines)
  return
end
if problem then
  return result({ message = problem })
end
local old, new = bytes and decode(bytes) or '', buffer_text()
if bytes and old == new then
  return result({ message = against == 'git' and 'No changes since the last commit.' or 'No unsaved changes.' })
end
local diff = vim.text and vim.text.diff or vim.diff -- It moved in nvim 0.12.
local lines = vim.split(diff(old, new, { ctxlen = 3 }), '\n', { plain = true, trimempty = true })
local label = against == 'git' and 'last commit' or 'saved'
table.insert(lines, 1, '--- ' .. (bytes and ('%s (%s)'):format(name, label) or '/dev/null'))
table.insert(lines, 2, ('+++ %s (in nvimg)'):format(name))
-- A file that isn't in the last commit would be left with nothing in it.
return result({ lines = lines, can_discard = bytes ~= nil or against == 'saved' })
