import unittest
from unittest.mock import patch
import dual

class ReconnectTests(unittest.TestCase):
    def test_changed_address(self):
        for path in ['/dev/bus/usb/001/005','/dev/bus/usb/002/002']:
            with patch('dual.usb_inventory',return_value={'status':'ok','devices':[path]}), patch('dual.usb_call',return_value={'status':'identified','vid':3315,'pid':37489}) as call:
                self.assertEqual(dual.usb_identify()['status'],'identified')
                call.assert_called_once_with(path,'usb_probe')
    def test_multiple(self):
        paths=['/dev/bus/usb/001/001','/dev/bus/usb/002/002']
        with patch('dual.usb_inventory',return_value={'status':'ok','devices':paths}),patch('dual.usb_call',side_effect=[{'status':'different_device'},{'status':'identified','vid':3315,'pid':37489}]) as call:
            self.assertEqual(dual.usb_identify()['status'],'identified')
            self.assertEqual(call.call_count,2)
    def test_no_device(self):
        with patch('dual.usb_inventory',return_value={'status':'ok','devices':[]}):
            self.assertEqual(dual.usb_identify()['status'],'no_usb_device')
    def test_invalid_path(self):
        with patch('dual.usb_inventory',return_value={'status':'ok','devices':['bad']}),patch('dual.usb_call') as call:
            self.assertEqual(dual.usb_identify()['status'],'no_usb_device')
            call.assert_not_called()
