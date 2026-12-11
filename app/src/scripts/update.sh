
# Run the version that nvimg has installed, if any. (Added from update.sh; see Updates.java.)
case "$( uname )" in        #(
  Darwin* ) updates="$HOME/Library/Application Support/nvimg/app" ;; #(
  * )
    case $XDG_DATA_HOME in  #(
      /* ) updates=$XDG_DATA_HOME/nvimg/app ;; #(
      * )  updates=$HOME/.local/share/nvimg/app ;;
    esac ;;
esac
update=
original=
if [ -r "$updates/current" ] ; then
    read -r update original < "$updates/current"
fi
if [ "$original" = "__VERSION__" ] && [ "$update" != "$original" ] &&
        [ -x "$updates/v$update/bin/nvimg" ] ; then
    exec "$updates/v$update/bin/nvimg" "$@"
fi
