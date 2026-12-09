#!/system/bin/sh
# Run manually as Goldfinch shell. No privilege changes.
set -eu
printf 'uid='; id -u
id -Z
if [ -x /data/local/tmp/uwb-probe ]; then /data/local/tmp/uwb-probe || :; else echo 'native probe not installed'; fi
sh /sdcard/Download/goldfinch-export.sh
