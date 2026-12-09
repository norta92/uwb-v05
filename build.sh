#!/bin/sh
set -eu
cd "$(dirname "$0")"
clang -std=c17 -O2 -Wall -Wextra -Werror probe.c -o probe
clang -std=c17 -O2 -Wall -Wextra -Werror usb_probe.c -o usb_probe
python3 -m unittest discover -v
clang -std=c17 -O2 -Wall -Wextra -Werror ar9271_boot.c -o ar9271_boot
./ar9271_boot --selftest
