import unittest
from unittest.mock import patch
import uwb

class InteractiveTests(unittest.TestCase):
    @patch("uwb.command", return_value={"status":"error","error":"Permission denied"})
    def test_monitor_blocked(self, cmd):
        self.assertEqual(uwb.monitor_attempt("wlan0")["status"], "blocked")
        cmd.assert_called_once_with("iw","dev","wlan0","info")

    @patch("uwb.command", return_value={"status":"ok","output":"Interface wlan0\n\ttype managed\n"})
    def test_managed_not_monitor(self, cmd):
        self.assertEqual(uwb.monitor_attempt("wlan0")["status"], "not_enabled")
        self.assertEqual(cmd.call_count, 1)

    @patch("uwb.command", return_value={"status":"ok","output":"\ttype monitor\n"})
    def test_monitor_not_capture(self, cmd):
        self.assertFalse(uwb.monitor_attempt("mon0")["capture_verified"])

    @patch("uwb.command", return_value={"status":"ok","output":"[{\"ssid\":\"lab\"}]"})
    def test_scan_source(self, cmd):
        self.assertIn("not monitor", uwb.access_points()["source"])

    @patch("uwb.command", return_value={"status":"ok","output":"[null]"})
    def test_invalid_scan(self, cmd):
        self.assertEqual(uwb.access_points()["status"], "invalid_scan")

    def test_invalid_interface(self):
        self.assertEqual(uwb.monitor_attempt("../bad")["status"], "invalid_interface")

if __name__ == "__main__":
    unittest.main()
