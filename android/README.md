# Universal WiFi Bridge Android 0.5.5

Native Android USB Host and platform Wi-Fi scan. AR9271 firmware and HTC/WMI control are physically verified by operator logs. Version 0.5.3 attempted experimental RF setup but produced no verified USB RX frames on TCL T803E. Version 0.5.4 corrects the misleading initial status and rate-limits diagnostic inventory to once per three seconds. This is a diagnostic/UI correction, not an RF fix or Wifit3 integration. See docs/ANDROID_VALIDATION.md for historical evidence.

0.5.5 adds a native USB permission cooldown inspired by the documented Wifit3 Termux policy (30 seconds, exponential, capped at 10 minutes; reset on topology change or successful grant). It does not embed Wifit3 or change RF initialization. Manual retry remains necessary after a denial. Reference: https://github.com/norta92/wifit3-termux/blob/5594ea0d0fd58fb25a903bcd8b4db4c8966fffc7/docs/TERMUX.md
