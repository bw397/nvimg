-- The usual keys for saving, closing and quitting. Not in terminals, whose programs use them too.
-- Runs before the user's config, so that can override these. That's too soon for nvim's own mappings
-- though, which would override these, so a --cmd argument calls the function it defines later on.
local close_script = ... -- The text of close.lua.
local close = assert(loadstring(close_script, '=close.lua'))

local function try(fn, ...)
  local ok, err = pcall(fn, ...)
  if not ok then
    local text = tostring(err)
    vim.api.nvim_echo({ { text:match('E%d+: [^\n]*') or text, 'ErrorMsg' } }, true, {})
  end
end

local function map(key, fn, desc)
  vim.keymap.set({ 'n', 'x', 's', 'i' }, key, function()
    try(fn)
  end, { desc = desc })
end

function _G._nvimg_map_keys()
  map('<C-s>', function()
    if vim.api.nvim_buf_get_name(0) == '' and vim.bo.buftype == '' then
      vim.cmd.stopinsert()
      vim.api.nvim_feedkeys(vim.keycode('<Esc>:write '), 'n', false) -- For a name to be typed.
    else
      vim.cmd('confirm write')
    end
  end, 'Save')

  -- nvim waits for the next key if any mappings start with this, as these of its own do.
  for _, key in ipairs({ '<C-w>d', '<C-w><C-d>' }) do
    pcall(vim.keymap.del, 'n', key)
  end
  map('<C-w>', function()
    vim.cmd.stopinsert()
    close(vim.api.nvim_get_current_tabpage(), vim.api.nvim_get_current_win())
  end, 'Close window')

  map('<C-q>', function()
    vim.cmd('confirm qall')
  end, 'Quit')
end
