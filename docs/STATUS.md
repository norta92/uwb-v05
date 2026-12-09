# Capability status

| Feature | Status |
|---|---|
| AR9271 USB descriptor | Reported verified on device |
| Firmware upload and HTC READY | Reported verified on device |
| USB supervisor | Implemented, hardware reconnect pending |
| Kernel monitor type query | Implemented; permissions may block |
| Android AP listing | Implemented, device test pending |
| Actual monitor activation | Not implemented |
| Raw RX and PCAP | Not implemented |
| Persistent USB session | Not implemented |

Acceptance gates: run existing tests; test menu on Android; verify permission failures are reported; reconnect USB and confirm new address; verify AP records are from Android and never labeled monitor frames. Future driver work requires persistent descriptor ownership, HTC services, WMI, RX validation on authorized lab network. Historical reports in evidence/ remain unchanged.
