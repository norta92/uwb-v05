import unittest
from unittest.mock import patch
import bridge
class Tests(unittest.TestCase):
    def test_privacy(self):
        with patch.object(bridge,'ANDROID',True),patch.object(bridge,'run',return_value={'status':'ok','output':'Wifi is connected to SECRET\nRSSI: -52, Frequency: 2412, Tx Link speed: 135'}):
            r=bridge.telemetry(); self.assertEqual(r['metrics']['rssi'],-52);self.assertNotIn('SECRET',str(r));self.assertTrue(r['connected'])
    def test_denied(self):
        r=bridge.run(['sh','-c','echo Permission denied >&2; exit 1']);self.assertEqual(r['status'],'denied')
    def test_missing(self):self.assertEqual(bridge.run(['/nonexistent-bridge-test'])['status'],'unavailable')
    def test_native(self):
        import json,subprocess
        p=subprocess.run([str(bridge.ROOT/'probe')],capture_output=True,text=True,timeout=12)
        self.assertIn(json.loads(p.stdout)['status'],('ok','error','denied','unsupported'))
    def test_audit(self):self.assertIn(bridge.audit()['selected_backend'],('android','nl80211_inventory','none'))
