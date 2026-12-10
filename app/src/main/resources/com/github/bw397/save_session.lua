-- Saves the tabs, windows and cursor positions, for another nvim to start with.
local file = ...

local options = vim.o.sessionoptions
vim.o.sessionoptions = 'blank,buffers,curdir,folds,help,tabpages,winsize'
local ok, err = pcall(vim.cmd.mksession, { args = { file }, bang = true, magic = { file = false, bar = false } })
vim.o.sessionoptions = options
if not ok then
  error(err, 0)
end
