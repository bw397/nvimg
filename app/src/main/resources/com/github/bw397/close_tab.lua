-- Closes a tab and the buffers in it, except those also on show in another tab. Asks first about
-- unsaved changes, and if cancelled leaves everything as it was.
local tab = ...

if not vim.api.nvim_tabpage_is_valid(tab) then
  return
end
-- The last tab can't be closed on its own, so closing it quits, as with :quit.
if #vim.api.nvim_list_tabpages() == 1 then
  vim.cmd('confirm qall')
  return
end

local function buffers(of)
  local result = {}
  for _, win in ipairs(vim.api.nvim_tabpage_list_wins(of)) do
    result[vim.api.nvim_win_get_buf(win)] = true
  end
  return result
end

local closing = buffers(tab)
for _, other in ipairs(vim.api.nvim_list_tabpages()) do
  if other ~= tab then
    for buf in pairs(buffers(other)) do
      closing[buf] = nil
    end
  end
end
for buf in pairs(closing) do
  if not vim.bo[buf].buflisted then
    closing[buf] = nil -- Help, or a plugin's own.
  end
end

local function ask(question, choices)
  vim.api.nvim_set_current_tabpage(tab) -- To show what's being asked about.
  vim.cmd.redraw()
  local ok, choice = pcall(vim.fn.confirm, question, choices, 1) -- Ctrl-C is an error.
  return ok and choice or 0
end

-- Returns whether to go ahead.
local function confirm_close(buf)
  local options = vim.bo[buf]
  local name = vim.fn.fnamemodify(vim.api.nvim_buf_get_name(buf), ':~:.')
  if options.buftype == 'terminal' then
    local running = vim.fn.jobwait({ options.channel }, 0)[1] == -1
    return not running or ask(('Stop "%s"?'):format(name), '&Yes\n&No') == 1
  end
  if not options.modified or (options.buftype ~= '' and options.buftype ~= 'acwrite') then
    return true
  end
  local question = ('Save changes to "%s"?'):format(name ~= '' and name or '[No Name]')
  local choice = ask(question, '&Yes\n&No\n&Cancel')
  if choice == 1 then
    vim.api.nvim_buf_call(buf, function()
      vim.cmd('silent write') -- Its message would need Enter to be pressed.
    end)
    return not vim.bo[buf].modified
  end
  return choice == 2
end

for buf in vim.spairs(closing) do
  if not confirm_close(buf) then
    return
  end
end

vim.cmd(('tabclose! %d'):format(vim.api.nvim_tabpage_get_number(tab)))
for buf in pairs(closing) do
  -- It may have gone along with its window.
  if vim.api.nvim_buf_is_valid(buf) then
    vim.cmd(('bdelete! %d'):format(buf))
  end
end
