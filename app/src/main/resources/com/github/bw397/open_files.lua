-- Opens files in tabs, or goes to them where already open, and ends on the first of them.
local files = ...

local function same_file(a, b)
  return a == b or (a ~= '' and b ~= '' and (vim.uv.fs_realpath(a) or a) == (vim.uv.fs_realpath(b) or b))
end

local function find_window(file)
  for _, tab in ipairs(vim.api.nvim_list_tabpages()) do
    for _, win in ipairs(vim.api.nvim_tabpage_list_wins(tab)) do
      if same_file(vim.api.nvim_buf_get_name(vim.api.nvim_win_get_buf(win)), file) then
        return win
      end
    end
  end
end

-- An untouched new tab, to be used rather than left behind.
local function is_blank_tab()
  return #vim.api.nvim_tabpage_list_wins(0) == 1
    and vim.api.nvim_buf_get_name(0) == ''
    and vim.bo.buftype == ''
    and not vim.bo.modified
    and vim.api.nvim_buf_line_count(0) == 1
    and vim.api.nvim_buf_get_lines(0, 0, 1, false)[1] == ''
end

local function open(file)
  local win = find_window(file)
  if win then
    vim.api.nvim_set_current_win(win)
    return
  end
  local command = { cmd = 'edit', args = { file }, magic = { file = false, bar = false } }
  if not is_blank_tab() then
    command.cmd = 'tabedit'
    command.range = { #vim.api.nvim_list_tabpages() } -- After the last tab.
  end
  vim.cmd(command)
end

local function open_all()
  if vim.fn.mode():match('^[iRt]') then
    vim.cmd.stopinsert()
  end
  local first
  for _, file in ipairs(files) do
    local ok, err = pcall(open, file)
    if ok then
      first = first or vim.api.nvim_get_current_win()
    else
      vim.notify(tostring(err), vim.log.levels.ERROR)
    end
  end
  if first and vim.api.nvim_win_is_valid(first) then
    vim.api.nvim_set_current_win(first)
  end
end

if vim.v.vim_did_enter == 1 then
  open_all()
else
  vim.api.nvim_create_autocmd('VimEnter', { once = true, callback = vim.schedule_wrap(open_all) })
end
