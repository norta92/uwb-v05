"""Interactive radio supervisor; no claim of raw capture on USB boot."""
import hashlib
import json
import logging
from logging.handlers import RotatingFileHandler
import pathlib
import re
import subprocess
import time
import dual

ROOT = pathlib.Path(__file__).resolve().parent
FIRMWARE = ROOT / "firmware/htc_9271-1.4.0.fw"
SHA256 = "78f7d592a95b419a02fde7440f30c606fc31a871cf0ce150ced40d4857173eb0"
LOG = logging.getLogger("uwb")

def configure_log():
    directory = ROOT / "logs"
    directory.mkdir(mode=0o700, exist_ok=True)
    handler = RotatingFileHandler(directory / "uwb.log", maxBytes=1024*1024, backupCount=3)
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(message)s"))
    LOG.addHandler(handler)
    LOG.setLevel(logging.INFO)

def command(*args):
    try:
        p = subprocess.run(args, capture_output=True, text=True, timeout=20)
        return {"status": "ok" if p.returncode == 0 else "error",
                "exit": p.returncode, "output": p.stdout, "error": p.stderr}
    except (OSError, subprocess.TimeoutExpired) as e:
        return {"status": "error", "error": str(e)}

def interfaces():
    result = command("iw", "dev")
    names = re.findall(r"^\s*Interface\s+(\S+)", result.get("output", ""), re.M)
    return {"kernel_interfaces": names, "kernel_query": result,
            "android_wifi": command("termux-wifi-connectioninfo")["status"],
            "usb": dual.usb_inventory()}

def firmware_ok():
    try:
        return hashlib.sha256(FIRMWARE.read_bytes()).hexdigest() == SHA256
    except OSError:
        return False

def monitor_attempt(name):
    if not re.fullmatch(r"[a-zA-Z0-9_.-]{1,15}", name):
        return {"status": "invalid_interface"}
    info = command("iw", "dev", name, "info")
    if info["status"] != "ok":
        return {"status": "blocked", "stage": "interface_query", "detail": info}
    if re.search(r"^\s*type monitor\s*$", info["output"], re.M):
        return {"status": "monitor_interface_present", "capture_verified": False}
    return {"status": "not_enabled", "reason": "No automatic alteration of the active Android interface",
            "detail": info}

def access_points():
    result = command("termux-wifi-scaninfo")
    if result["status"] != "ok":
        return result
    try:
        rows = json.loads(result["output"])
        if not isinstance(rows, list):
            raise ValueError("Expected array")
        if any(not isinstance(row, dict) for row in rows):
            raise ValueError("Expected scan records")
    except ValueError as e:
        return {"status": "invalid_scan", "error": str(e)}
    return {"status": "ok", "source": "Android last scan (not monitor capture)", "access_points": rows}

def show(result, sensitive=False):
    print(json.dumps(result, ensure_ascii=False, indent=2))
    LOG.info("%s", {"status": result.get("status", "inventory")} if sensitive else result)

def supervise():
    if not firmware_ok():
        show({"status": "firmware_missing_or_hash_mismatch"})
        return
    previous = None
    print("Esperando AR9271. Ctrl+C para volver al menú.")
    while True:
        inventory = dual.usb_inventory()
        paths = tuple(sorted(set(inventory.get("devices", []))))
        key = (inventory.get("status"), paths)
        if key != previous:
            result = dual.usb_identify()
            show(result)
            if result.get("status") == "identified":
                boot = dual.usb_call(result["usb_path"], "usb-boot.sh")
                show(boot)
                print("HTC READY no implica sesión persistente ni modo monitor.")
            previous = key
        time.sleep(2)

def main():
    configure_log()
    while True:
        try:
            print("\nUniversal WiFi Bridge — Interactive 0.6\n"
                  "1. Detectar interfaces\n2. AR9271: inicializar y vigilar reconexiones\n"
                  "3. Consultar modo monitor (interfaz kernel)\n4. Puntos de acceso Android\n"
                  "5. Actualizar lista de puntos de acceso (Ctrl+C para volver)\n"
                  "6. Estado de monitor AR9271\n7. Ver log\n0. Salir")
            choice = input("> ").strip()
            if choice == "0": return
            if choice == "1": show(interfaces(), sensitive=True)
            elif choice == "2": supervise()
            elif choice == "3":
                found = interfaces()
                names = found["kernel_interfaces"]
                if not names:
                    show({"status": "blocked", "detail": found["kernel_query"]})
                    continue
                for i, name in enumerate(names, 1): print(i, name)
                selected = input("Interfaz: ").strip()
                if selected.isdecimal() and 1 <= int(selected) <= len(names):
                    show(monitor_attempt(names[int(selected)-1]))
            elif choice == "4": show(access_points(), sensitive=True)
            elif choice == "5":
                while True:
                    show(access_points(), sensitive=True)
                    time.sleep(15)
            elif choice == "6":
                show({"status": "not_implemented", "stage": "HTC services/WMI/RX",
                      "capture_verified": False})
            elif choice == "7":
                path = ROOT / "logs/uwb.log"
                print(path.read_text(errors="replace")[-12000:] if path.exists() else "Sin log")
        except KeyboardInterrupt:
            print("\nOperación detenida.")
        except EOFError:
            return

if __name__ == "__main__":
    main()
