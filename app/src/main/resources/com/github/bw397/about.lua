-- What the About dialog shows about nvim.
return {
  version = tostring(vim.version()),
  path = vim.v.progpath,
  config = vim.env.MYVIMRC or 'None loaded',
}
