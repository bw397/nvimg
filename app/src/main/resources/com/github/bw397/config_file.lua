-- The user's config file, or where to create one.
local file = vim.env.MYVIMRC
return file and file ~= '' and file or vim.fs.joinpath(vim.fn.stdpath('config'), 'init.lua')
