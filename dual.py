"""Unified, read-only radio inventory. USB identification is not a capture driver."""
import argparse
import json
import pathlib
import re
import subprocess
import time
import bridge

ROOT = pathlib.Path(__file__).resolve().parent

def usb_inventory():
    r = bridge.run(['termux-usb', '-l'])
    try:
        devices = json.loads(r.pop('output', ''))
        if not isinstance(devices, list) or any(not isinstance(x, str) for x in devices):
            raise ValueError('invalid list')
    except ValueError:
        return {'status': r['status'] if r['status'] != 'ok' else 'invalid_response', 'devices': []}
    return {'status': r['status'], 'devices': devices, 'identity_verified': False}

def usb_call(path, executable):
    try:
        p = subprocess.run(['termux-usb', '-r', '-e', str(ROOT/executable), path], capture_output=True, text=True, timeout=180)
        for line in reversed(p.stdout.splitlines()):
            try:
                obj = json.loads(line)
                if isinstance(obj, dict) and obj.get('backend') == 'ar9271':
                    return {**obj, 'usb_path': path}
            except ValueError:
                pass
        return {'status':'no_descriptor_result','usb_path':path,'exit':p.returncode,'diagnostic':(p.stdout+p.stderr)[:1000]}
    except subprocess.TimeoutExpired:
        return {'status':'timeout','usb_path':path}
    except OSError as e:
        return {'status':'unavailable','errno':e.errno,'usb_path':path}


def usb_identify(boot=False):
    if boot and not (ROOT/'firmware/htc_9271-1.4.0.fw').is_file():
        return {'status':'firmware_missing'}
    inventory = usb_inventory()
    if inventory['status'] != 'ok':
        return {'status':inventory['status']}
    attempts = []
    for path in dict.fromkeys(inventory['devices']):
        if not re.fullmatch(r'/dev/bus/usb/[0-9]+/[0-9]+', path):
            continue
        result = usb_call(path, 'usb_probe')
        if result.get('status') == 'identified' and (result.get('vid'), result.get('pid')) == (3315,37489):
            return usb_call(path, 'usb-boot.sh') if boot else result
        attempts.append(result)
    return {'status':'ar9271_not_found' if attempts else 'no_usb_device','attempts':attempts}


def usb_watch(interval):
    # Revalidate after enumeration changes; never reload firmware in a loop.
    previous = None
    verified = None
    while True:
        inventory = usb_inventory()
        paths = tuple(sorted(set(inventory['devices'])))
        key = (inventory['status'], paths)
        if key != previous or verified is None:
            result = usb_identify()
            if result != verified:
                print(json.dumps(result), flush=True)
            verified = result if result.get('status') == 'identified' else None
            previous = key
        time.sleep(interval)

def snapshot(path):
    try:
        with pathlib.Path(path).open() as f:
            text = f.read(4097)
        if len(text)>4096 or not text.startswith('bridge_snapshot_v1\n') or not text.endswith('end_snapshot\n'):
            return {'status':'invalid_snapshot'}
        stamp = re.search(r'^epoch=(\d+)$', text, re.M)
        if not stamp or not re.search(r'^uid=2000$', text, re.M):
            return {'status':'invalid_snapshot'}
        age = time.time()-int(stamp[1])
        metrics = {k:int(m[1]) for k,label in [('rssi','RSSI'),('frequency_mhz','Frequency'),('tx_mbps','Tx Link speed'),('rx_mbps','Rx Link speed'),('link_mbps','Link speed')] if (m:=re.search(r'^'+label+r':\s*(-?\d+)$',text,re.M|re.I))}
        return {'status':'ok' if metrics and -5<=age<=120 else 'stale' if metrics else 'no_metrics','age_seconds':round(age,1),'metrics':metrics,'trust':'local_file_unverified'}
    except OSError as e:
        return {'status':'unavailable','errno':e.errno}

def audit(path):
    internal = bridge.audit()
    return {'version':'0.5.0','mediatek':internal,'goldfinch_snapshot':snapshot(path),'ar9271_usb':usb_inventory(),'monitor_capture':{'mediatek':'not_verified','ar9271':'not_implemented'}}

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=['audit','usb-list','usb-identify','usb-boot','usb-watch','snapshot','watch'])
    p.add_argument('--snapshot',default='/sdcard/Download/bridge-goldfinch.txt')
    p.add_argument('--samples',type=int,default=10)
    p.add_argument('--interval',type=float,default=3)
    a=p.parse_args()
    if not 1<=a.samples<=1000 or not .5<=a.interval<=3600:p.error('invalid sampling bounds')
    if a.mode=='usb-watch':
        try: usb_watch(a.interval)
        except KeyboardInterrupt: pass
    elif a.mode=='watch':
        for i in range(a.samples):
            r=bridge.telemetry()
            print(json.dumps({'sample':i,'timestamp_ns':time.time_ns(),**r}),flush=True)
            if r['status']!='ok':break
            if i+1<a.samples:time.sleep(a.interval)
    else:
        r={'audit':lambda:audit(a.snapshot),'usb-list':usb_inventory,'usb-identify':usb_identify,'usb-boot':lambda:usb_identify(True),'snapshot':lambda:snapshot(a.snapshot)}[a.mode]()
        print(json.dumps(r,indent=2))
if __name__=='__main__':main()
