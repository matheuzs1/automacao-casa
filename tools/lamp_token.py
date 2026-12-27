"""Fetches the Xiaomi lamp's local key and hands it to the phone app.

The user signs in to Xiaomi by scanning a QR code. The key is checked against the lamp
(read-only) and written into the app's private storage over adb; it is never printed.

Sign-in code: tools/vendor/xiaomi_token_extractor.py, from
https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor (unmodified).
"""
import hashlib
import io
import itertools
import json
import os
import socket
import struct
import subprocess
import sys
import threading
import time
import tkinter as tk

from Crypto.Cipher import AES
from Crypto.Util.Padding import pad, unpad
from PIL import Image, ImageTk

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "vendor"))
sys.argv = sys.argv[:1]  # the vendored module parses argv on import
import xiaomi_token_extractor as xiaomi  # noqa: E402

xiaomi.print_if_interactive = lambda value="": None  # it prints tokens

ADB = os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk", "platform-tools", "adb.exe")
PACKAGE = "com.greeac.mobile"
# The lamp ignores an id it has just seen.
ids = itertools.count(int(time.time()) % 9000 + 1)
REGIONS = ["us", "sg", "de", "i2", "ru", "in", "tw", "cn"]  # Brazil is usually on us or sg


def miio(ip, token, method, params):
    """One encrypted miIO request."""
    key = hashlib.md5(token).digest()
    iv = hashlib.md5(key + token).digest()
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.settimeout(3)
        s.sendto(bytes.fromhex("21310020" + "ff" * 28), (ip, 54321))
        hello = s.recv(1024)
        stamp = struct.unpack(">I", hello[12:16])[0] + 1
        body = AES.new(key, AES.MODE_CBC, iv).encrypt(pad(json.dumps({"id": next(ids), "method": method, "params": params}).encode() + b"\0", 16))
        head = struct.pack(">HHI4sI", 0x2131, 32 + len(body), 0, hello[8:12], stamp)
        s.sendto(head + hashlib.md5(head + token + body).digest() + body, (ip, 54321))
        reply = s.recv(4096)
    return json.loads(unpad(AES.new(key, AES.MODE_CBC, iv).decrypt(reply[32:]), 16).rstrip(b"\0"))


def sign_in():
    """Shows a QR code and waits; when it expires, shows a fresh one."""
    while True:
        account = xiaomi.QrCodeXiaomiCloudConnector()
        # The vendored code sets no timeout, and one silent server would hang it forever.
        plain = account._session.request
        account._session.request = lambda *a, _plain=plain, **k: _plain(*a, **{"timeout": 12, **{x: y for x, y in k.items() if y is not None}})
        try:
            if account.login():
                return account
            reason = "not completed"
        except Exception as e:  # the vendored code raises when the code expires
            reason = type(e).__name__
        print(f"qr renewed ({reason})", flush=True)
        time.sleep(1)


def lights(account):
    """Every light in the account, across regions and homes. A dead region is skipped."""
    for server in REGIONS:
        try:
            yield from lights_in(account, server)
        except Exception as e:
            print(f"region {server}: {type(e).__name__}", flush=True)


def lights_in(account, server):
    homes = []
    own = account.get_homes(server)
    for h in ((own or {}).get("result") or {}).get("homelist") or []:
        homes.append((h["id"], account.userId))
    shared = account.get_dev_cnt(server)
    for h in (((shared or {}).get("result") or {}).get("share") or {}).get("share_family") or []:
        homes.append((h["home_id"], h["home_owner"]))
    for home, owner in homes:
        found = account.get_devices(server, home, owner)
        for d in ((found or {}).get("result") or {}).get("device_info") or []:
            print(f"device: {d.get('name')} | {d.get('model')} | {d.get('localip')} | region {server}", flush=True)
            if ".light." in (d.get("model") or "") and d.get("token"):
                yield d


def send_to_phone(setup):
    r = subprocess.run([ADB, "-d", "shell", f"run-as {PACKAGE} sh -c 'mkdir -p files && cat > files/lamp_setup.json && wc -c < files/lamp_setup.json'"],
                       input=json.dumps(setup).encode(), capture_output=True, timeout=30)
    ok = r.returncode == 0 and r.stdout.strip().isdigit()
    print("sent to phone:", ok, "" if ok else r.stderr.decode(errors="ignore")[:200], flush=True)
    return ok


def answers(setup, tries=8):
    """Reads the lamp to check the key. This model ignores MIoT calls; it wants get_prop."""
    for i in range(tries):
        try:
            reply = miio(setup["ip"], bytes.fromhex(setup["token"]), "get_prop", ["power", "bright", "ct", "rgb", "color_mode"])
            print("lamp answers:", reply.get("result") or reply.get("error"), flush=True)
            return "result" in reply
        except Exception as e:
            print(f"try {i + 1}: {type(e).__name__}", flush=True)
            time.sleep(1)
    return False


def main():
    win = tk.Tk()
    win.title("Conectar lâmpada Xiaomi")
    win.attributes("-topmost", True)
    win.configure(padx=24, pady=18, bg="white")
    tk.Label(win, bg="white", font=("Segoe UI", 12), justify="left", text=(
        "Escaneie com a câmera do celular (ou com o Mi Home)\ne entre na mesma conta Xiaomi da lâmpada.")).pack(anchor="w")
    picture = tk.Label(win, bg="white", width=60, height=20)
    picture.pack(pady=10)
    status = tk.Label(win, bg="white", fg="#1868E2", font=("Segoe UI", 12), wraplength=420, justify="left", text="Abrindo login da Xiaomi…")
    status.pack(anchor="w")
    say = lambda text: win.after(0, lambda: status.config(text=text))

    def show(data, **_):
        def draw():
            win.qr = ImageTk.PhotoImage(Image.open(io.BytesIO(data)).resize((360, 360)))
            picture.config(image=win.qr, width=360, height=360)
            status.config(text="Esperando você escanear…")
        win.after(0, draw)

    xiaomi.present_image_image = show

    def work():
        try:
            account = sign_in()
            print("signed in", flush=True)
            say("Conectado. Procurando a lâmpada…")
            for d in lights(account):
                setup = {"ip": d["localip"], "token": d["token"], "did": str(d["did"]), "model": d["model"], "name": d["name"]}
                # Hand the key over first: a sign-in is precious, the check below can be repeated.
                while not send_to_phone(setup):
                    say("Achei a lâmpada. Ligue o celular no cabo para receber a chave…")
                    time.sleep(3)
                say("Chave enviada ao celular. Testando a lâmpada…")
                if answers(setup):
                    say("Pronto! Lâmpada conectada. Pode fechar.")
                    win.after(2500, win.destroy)
                    return
                say("Chave enviada, mas a lâmpada não respondeu ao teste. Pode fechar.")
                return
            say("Não achei nenhuma lâmpada nesta conta Xiaomi.")
        except Exception as e:
            print("error:", type(e).__name__, flush=True)
            say(f"Deu erro: {type(e).__name__}")

    threading.Thread(target=work, daemon=True).start()
    win.mainloop()


if __name__ == "__main__":
    main()
