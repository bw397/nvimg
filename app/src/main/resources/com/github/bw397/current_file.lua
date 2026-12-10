-- Tells the file explorer which file is in the current window, and when files may have changed.
-- Runs before the user's config, so as not to miss the first file.

local channel = vim.iter(vim.api.nvim_list_chans()):find(function(chan)
  return chan.stream == 'stdio'
end).id
local scheduled = false

local function report()
  scheduled = false
  if vim.api.nvim_win_get_config(0).relative ~= '' then
    return -- A popup: the file is the one behind it.
  end
  local name = vim.api.nvim_buf_get_name(0)
  local is_file = vim.bo.buftype == '' and not name:match('^%a[%w+.-]+://')
  if not is_file and vim.fn.isdirectory(name) == 0 then
    name = '' -- Help, a terminal or the like.
  end
  vim.rpcnotify(channel, 'nvimg_file', name, vim.fn.getcwd())
end

vim.api.nvim_create_autocmd(
  { 'VimEnter', 'BufEnter', 'BufFilePost', 'BufWritePost', 'TermOpen', 'ShellCmdPost' },
  {
    group = vim.api.nvim_create_augroup('nvimg_current_file', {}),
    callback = function()
      -- Later, as one report will do for a burst of events, and things will have settled.
      if not scheduled then
        scheduled = true
        vim.schedule(report)
      end
    end,
  }
)
