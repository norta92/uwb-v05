import json
import pathlib
import subprocess
import tempfile
import time
import unittest
from unittest.mock import patch
import dual
class DualTests(unittest.TestCase):
    def test_usb_inventory(self):
        with patch('bridge.run',return_value={'status':'ok','output':'["/dev/bus/usb/001/002"]'}):
            self.assertEqual(len(dual.usb_inventory()['devices']),1)
    def test_invalid_inventory(self):
        with patch('bridge.run',return_value={'status':'ok','output':'{}'}):
            self.assertEqual(dual.usb_inventory()['status'],'invalid_response')
    def test_usb_invalid_fd(self):
        r=subprocess.run([str(dual.ROOT/'usb_probe'),'-1'],capture_output=True,text=True)
        self.assertEqual(json.loads(r.stdout)['stage'],'argument')
    def test_usb_wrong_fd(self):
        r=subprocess.run([str(dual.ROOT/'usb_probe'),'0'],stdin=subprocess.DEVNULL,capture_output=True,text=True)
        self.assertEqual(json.loads(r.stdout)['stage'],'get_descriptor')
    def test_snapshot(self):
        with tempfile.TemporaryDirectory() as d:
            p=pathlib.Path(d)/'s';p.write_text(f'bridge_snapshot_v1\nuid=2000\nepoch={int(time.time())}\nRSSI: -52\nend_snapshot\n')
            self.assertEqual(dual.snapshot(p)['metrics']['rssi'],-52)
            self.assertEqual(dual.snapshot(p)['status'],'ok')
            p.write_text('bad');self.assertEqual(dual.snapshot(p)['status'],'invalid_snapshot')
    def test_stale(self):
        with tempfile.TemporaryDirectory() as d:
            p=pathlib.Path(d)/'s';p.write_text('bridge_snapshot_v1\nuid=2000\nepoch=1\nRSSI: -52\nend_snapshot\n');self.assertEqual(dual.snapshot(p)['status'],'stale')
