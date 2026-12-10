-- The tabs showing a file with unsaved changes.

-- Not vim.bo: before nvim 0.13, using that on another buffer makes nvim report its tabs again, and
-- nvimg runs this whenever it does.
local function is_modified(win)
  local buf = vim.api.nvim_win_get_buf(win)
  local buftype = vim.fn.getbufvar(buf, '&buftype')
  return (buftype == '' or buftype == 'acwrite') and vim.fn.getbufinfo(buf)[1].changed == 1
end

return vim.tbl_filter(function(tab)
  return vim.iter(vim.api.nvim_tabpage_list_wins(tab)):any(is_modified)
end, vim.api.nvim_list_tabpages())
