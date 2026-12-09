# Physical validation — 2026-12-09
Source: operator-provided console logs, not CI hardware tests.
## Android 0.3
TCL T803E MT6835, API 36, kernel 5.15.185. TP-Link AR9271 0cf3:9271. Two successful boots of firmware 51008 bytes, SHA-256 78f7d592a95b419a02fde7440f30c606fc31a871cf0ce150ced40d4857173eb0. HTC READY credits 33, size 320. WMI_CONTROL endpoint 1, max 1540. Connect response 0000000a0000000000030100000106040000. WMI version response 01000008000000000003000100010004, version 1.4. Both transactions repeated successfully. Android scan returned 12 fresh AP results. No raw capture, no RF setup, no monitor activation. USB session closes after protocol test. Old startup banner incorrectly displayed 0.2.
## Acceptance gates
No monitor success until actual RF configuration and validated reception on an authorized lab network. Keep Android AP scan separate. APK reference evidence is static, not proof of runtime parity.
