-- Does the font dialog's work. A font is a value of 'guifont'.
local action, font = ...

if action == 'start' then
  -- Runs before the user's config. The config's own font is noted, then replaced by the chosen one.
  vim.api.nvim_create_autocmd('VimEnter', {
    once = true,
    callback = function()
      vim.g.nvimg_config_font = vim.o.guifont
      if font ~= '' then
        vim.o.guifont = font
      end
    end,
  })
elseif action == 'get' then
  return { current = vim.o.guifont, config = vim.g.nvimg_config_font or vim.o.guifont }
elseif action == 'apply' then
  vim.o.guifont = font
end
