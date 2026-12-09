#!/system/bin/sh
# Explicit, one-shot collection. No command listener or privilege delegation.
set -eu
umask 077
out=/sdcard/Download/bridge-goldfinch.txt
{ printf 'bridge_snapshot_v1\n'; printf 'uid='; id -u; printf 'epoch='; date +%s; /system/bin/cmd wifi status 2>&1 | grep -Eio '(RSSI|Frequency|Tx Link speed|Rx Link speed|Link speed):[[:space:]]*-?[0-9]+' || :; printf 'end_snapshot\n'; } > "$out.tmp"
mv "$out.tmp" "$out"
printf '%s\n' "$out"
