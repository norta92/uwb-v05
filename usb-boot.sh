#!/data/data/com.termux/files/usr/bin/sh
set -eu
cd "$(dirname "$0")"
export AR9271_FIRMWARE="$PWD/firmware/htc_9271-1.4.0.fw"
exec ./ar9271_boot "$@"
