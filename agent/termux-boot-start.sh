#!/data/data/com.termux/files/usr/bin/bash

# Termux:Boot runs this without loading interactive shell aliases.
umask 077
log_dir="$HOME/.local/state/kryincraft"
mkdir -p "$log_dir" || exit 1
exec >> "$log_dir/boot.log" 2>&1

printf '[%s] Starting Indian Node\n' "$(date -Iseconds)"
if ! termux-wake-lock; then
    printf 'Could not acquire the Termux wake lock\n'
fi

bash "$HOME/fullstart.sh" </dev/null
result=$?
printf '[%s] fullstart.sh exited with status %s\n' "$(date -Iseconds)" "$result"
exit "$result"
