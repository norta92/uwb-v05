#!/usr/bin/env python3
"""Read-only WiFi bridge; no privilege changes or private ioctl calls."""
import argparse
import json
import os
import pathlib
import re
import subprocess
import time

ROOT = pathlib.Path(__file__).resolve().parent
ANDROID = pathlib.Path('/system/bin/cmd').exists()

def run(argv):
    try:
        p = subprocess.run(argv, capture_output=True, text=True, errors='replace', timeout=12)
        s = p.stdout + '\n' + p.stderr
        status = 'denied' if re.search(r'permission denial|permission denied|securityexception|not permitted', s, re.I) else 'unsupported' if re.search(r'not supported|not available|unknown command', s, re.I) else 'ok' if p.returncode == 0 else 'error'
        return {'status': status, 'exit': p.returncode, 'output': s.strip()[:16000]}
    except OSError as e:
        return {'status': 'unavailable', 'errno': e.errno}
    except subprocess.TimeoutExpired:
        return {'status': 'timeout'}

def read(path):
    try:
        return {'status': 'ok', 'output': pathlib.Path(path).read_text(errors='replace')[:16000]}
    except OSError as e:
        return {'status': 'denied' if e.errno in (1,13) else 'unavailable', 'errno': e.errno}

def telemetry():
    if not ANDROID:
        return {'status':'unavailable'}
    r = run(['/system/bin/cmd','wifi','status'])
    text = r.pop('output','')
    # Do not persist SSID, BSSID, MAC or IP addresses.
    fields = {'rssi':r'RSSI:\s*(-?\d+)', 'frequency_mhz':r'Frequency:\s*(\d+)', 'tx_mbps':r'Tx Link speed:\s*(\d+)', 'rx_mbps':r'Rx Link speed:\s*(\d+)', 'link_mbps':r'(?<!Tx )(?<!Rx )Link speed:\s*(\d+)'}
    r['metrics'] = {k:int(m.group(1)) for k,v in fields.items() if (m:=re.search(v,text,re.I))}
    r['connected'] = bool(re.search(r'Wifi is connected',text,re.I)) if r['status']=='ok' else None
    return r

def audit():
    p=run([str(ROOT/'probe')]); raw=p.pop('output','')
    try: p['result']=json.loads(raw)
    except ValueError: p['diagnostic']=raw[:500]
    modules=read('/proc/modules')
    if 'output' in modules:
        modules['output']=[l.split()[:5] for l in modules['output'].splitlines() if l.split() and l.split()[0] in ('wlan_drv_gen4m_6835','cfg80211','mac80211','wmt_drv','wmt_chrdev_wifi','connadp')]
    a={'version':'0.3.0','uid':os.getuid(),'kernel':os.uname().release,'netlink':p,'modules':modules,'context':read('/proc/self/attr/current'),'android':telemetry()}
    if ANDROID:
        for k,c in {'features':['pm','list','features'],'interfaces':['cmd','wifi','list-interface-names'],'supported':['cmd','wifi','get-wifi-supported-features']}.items():
            r=run(['/system/bin/'+c[0],*c[1:]])
            if k=='features' and 'output' in r:r['output']='\n'.join(x for x in r['output'].splitlines() if 'wifi' in x.lower())
            a[k]=r
    a["selected_backend"] = "android" if a["android"].get("metrics") else "nl80211_inventory" if p.get("result",{}).get("status")=="ok" and p.get("result",{}).get("records",0)>0 else "none"
    return a

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode',choices=['audit','watch'])
    parser.add_argument('--samples',type=int,default=10)
    parser.add_argument('--interval',type=float,default=3)
    args=parser.parse_args()
    if not 1<=args.samples<=1000 or not 0.5<=args.interval<=3600: parser.error('invalid sample count or interval')
    if args.mode=='audit': print(json.dumps(audit(),indent=2))
    else:
        for i in range(args.samples):
            print(json.dumps({'timestamp_ns':time.time_ns(),'sample':i,**telemetry()}),flush=True)
            if i+1<args.samples: time.sleep(args.interval)
if __name__=='__main__': main()
