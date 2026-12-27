"""Pairs the phone for wireless debugging via QR code (no typing).

Generates a one-off pairing name/password, shows them as a QR code, waits for the
phone to advertise itself over mDNS after scanning, then runs `adb pair` + `adb connect`.

Discovery uses zeroconf bound to the LAN address: adb's own mDNS can miss the pairing
service on a PC with VPN or virtual machine adapters.
"""
import os
import secrets
import socket
import subprocess
import sys
import tempfile
import time

import qrcode
from zeroconf import ServiceBrowser, Zeroconf

ADB = os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk", "platform-tools", "adb.exe")
PAIRING = "_adb-tls-pairing._tcp.local."
CONNECT = "_adb-tls-connect._tcp.local."


def adb(*args, timeout=30):
    r = subprocess.run([ADB, *args], capture_output=True, text=True, timeout=timeout)
    return (r.stdout + r.stderr).strip()


def lan_address():
    """Address of the adapter that reaches the router (no packet is sent)."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.connect(("192.168.0.1", 9))
        return s.getsockname()[0]


class Services:
    def __init__(self):
        self.found = {}

    def add_service(self, zc, kind, name):
        info = zc.get_service_info(kind, name, 3000)
        if info and info.parsed_addresses():
            v4 = [a for a in info.parsed_addresses() if ":" not in a]
            if v4:
                self.found[(kind, name.split(".")[0])] = f"{v4[0]}:{info.port}"
                print("visto:", kind.split(".")[0], self.found[(kind, name.split(".")[0])], flush=True)

    update_service = add_service

    def remove_service(self, zc, kind, name):
        self.found.pop((kind, name.split(".")[0]), None)


def main():
    name = "greeac-" + secrets.token_hex(3)
    password = secrets.token_hex(4)
    services = Services()
    zc = Zeroconf(interfaces=[lan_address()])
    ServiceBrowser(zc, [PAIRING, CONNECT], services)

    path = os.path.join(tempfile.gettempdir(), "greeac-pair-qr.png")
    qrcode.make(f"WIFI:T:ADB;S:{name};P:{password};;").save(path)
    os.startfile(path)
    print("QR aberto. No celular: Depuracao por Wi-Fi > Parear o dispositivo com um QR code > escaneie.", flush=True)

    adb("start-server")
    try:
        deadline = time.time() + 240
        while time.time() < deadline:
            endpoint = services.found.get((PAIRING, name))
            if endpoint:
                result = adb("pair", endpoint, password)
                print("pair:", result, flush=True)
                if "Successfully" not in result:
                    return 1
                for _ in range(15):
                    time.sleep(1)
                    target = next((v for (k, _n), v in list(services.found.items()) if k == CONNECT), None)
                    if target and "connected" in (out := adb("connect", target)) and "failed" not in out:
                        print("connect:", out, flush=True)
                        break
                print(adb("devices", "-l"), flush=True)
                return 0
            time.sleep(0.5)
        print("timeout: o celular nao apareceu", flush=True)
        return 1
    finally:
        zc.close()


if __name__ == "__main__":
    sys.exit(main())
