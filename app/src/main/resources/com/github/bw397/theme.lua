-- Does the theme dialog's work. A theme is a colorscheme's name and the 'background' to load it with.
local action, name, background = ...

local function current()
  return { name = vim.g.colors_name or 'default', background = vim.o.background }
end

local function apply(theme)
  -- Forget the old colorscheme, or changing 'background' would reload it, and it might change it back.
  vim.g.colors_name = nil
  vim.o.background = theme.background
  vim.cmd.colorscheme(theme.name)
end

if action == 'start' then
  -- Runs before the user's config. The config's own theme is noted, then replaced by the chosen one.
  vim.api.nvim_create_autocmd('VimEnter', {
    once = true,
    nested = true, -- So that ColorScheme autocommands run.
    callback = function()
      vim.g.nvimg_config_theme = current()
      if name ~= '' then
        local ok, err = pcall(vim.cmd.colorscheme, name)
        if not ok then
          vim.notify(tostring(err), vim.log.levels.WARN)
        end
      end
    end,
  })
elseif action == 'list' then
  return {
    names = vim.fn.getcompletion('', 'color'),
    current = current(),
    config = vim.g.nvimg_config_theme or current(),
  }
elseif action == 'apply' then
  apply({ name = name, background = background })
end
