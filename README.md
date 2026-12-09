# Universal WiFi Bridge — Interactive 0.6

Experimental Android/Termux radio tool for the TP-Link TL-WN722N v1 (AR9271) and the MediaTek internal radio. **Not a complete monitor-mode driver.** Android scan results are not raw 802.11 capture.

## Run
Install Termux and matching Termux:API app, grant requested USB and Wi-Fi/location permissions, then:
```sh
pkg install clang python termux-api git
git clone -b interactive-v06 https://github.com/norta92/uwb-v05.git
cd uwb-v05
sh build.sh
python3 uwb.py
```
For existing clones, switch to this branch after preserving local changes. Optional `iw` is used only for kernel-interface discovery. The menu works even when it is absent; errors are displayed.

## Interactive functions
- Discover kernel interfaces via iw, Android Wi-Fi API availability and USB device paths. USB identity is verified during initialization, not inferred from the path.
- AR9271 supervisor: checks SHA-256, waits for USB, identifies VID/PID, initializes firmware once per observed inventory change. Ctrl+C returns to menu. Android may request permission again. It does not keep a native session alive; transient disconnects between polls may be missed.
- Kernel monitor status: choose a discovered interface and query its type. Does not change the active Android interface. Reports permission errors.
- Android AP information: displays last available scan results and optionally refreshes the display every 15 seconds. Android controls scan freshness, permissions and throttling. Not a monitor listener.
- AR9271 monitor status: explicitly reports unimplemented HTC service negotiation, WMI and RX.
- Rotating local logs under logs/uwb.log; AP scan records and kernel inventory are not persisted by the interactive logger.

## Evidence and capability boundaries
User hardware output reported AR9271 VID/PID 0cf3:9271, HTC READY, 51008 firmware bytes, 33 credits, 320-byte credits. Same native Generic Netlink probe returned EACCES in Termux and Goldfinch shell. These are historical device reports, not new tests performed by this branch. USB boot releases the interface after READY; a persistent WMI session, RF setup, raw monitor RX and PCAP remain unimplemented. No RF transmission commands, NVRAM writes or permission bypass are included.

The repository **contains** firmware/htc_9271-1.4.0.fw, unlike the old archive README. The interactive supervisor requires SHA-256 78f7d592a95b419a02fde7440f30c606fc31a871cf0ce150ced40d4857173eb0 (recorded from user hardware session). The legacy dual.py boot command does not independently enforce this hash. Verify provenance and redistribution terms against upstream before publishing releases. Project license not yet selected.

## Layout
- uwb.py: interactive supervisor and AP display
- dual.py, bridge.py: legacy CLI and inventory/telemetry
- ar9271_boot.c, usb_probe.c, usb-boot.sh: native USB boot/identity
- probe.c, goldfinch-*.sh: MediaTek diagnostics
- test_*.py, build.sh: unit tests and native build
- evidence/: historical APK analysis, not a claim of runtime parity
- firmware/: firmware image
- docs/STATUS.md: capability matrix and development gates

## References
- https://github.com/termux/termux-api-package
- https://developer.android.com/develop/connectivity/wifi/wifi-scan
- https://developer.android.com/reference/android/hardware/usb/UsbDeviceConnection
- https://wireless.docs.kernel.org/en/latest/en/users/documentation/iw.html
- https://github.com/torvalds/linux/tree/master/drivers/net/wireless/ath/ath9k
- https://github.com/qca/open-ath9k-htc-firmware
