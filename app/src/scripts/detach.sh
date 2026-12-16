# Run Java in the background, in a session of its own, so that the command returns at once and
# closing the terminal doesn't close nvimg. (Replaces Gradle's exec; see build.gradle.kts.)
# Not for --nvimg-version, whose output another nvimg reads, nor with NVIMG_FOREGROUND set.
eval "last=\${$#}"
if [ -n "$NVIMG_FOREGROUND" ] || [ "$last" = --nvimg-version ] ; then
    exec "$JAVACMD" "$@"
fi
if command -v setsid > /dev/null 2>&1 ; then
    setsid "$JAVACMD" "$@" < /dev/null &
else
    # The Mac has no setsid.
    ( trap '' HUP ; exec "$JAVACMD" "$@" ) < /dev/null &
fi
