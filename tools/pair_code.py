"""Small window to pair the phone with its 6-digit code (fallback when the QR fails).

The user types the port and code shown on the phone. The code is only passed to `adb pair`;
it is never printed or logged.
"""
import os
import sys
import threading
import time
import tkinter as tk

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pair_qr as base  # noqa: E402
from zeroconf import ServiceBrowser, Zeroconf  # noqa: E402

services = base.Services()
zc = Zeroconf(interfaces=[base.lan_address()])
ServiceBrowser(zc, [base.PAIRING, base.CONNECT], services)

win = tk.Tk()
win.title("Parear celular")
win.attributes("-topmost", True)
win.geometry("470x330")
win.configure(padx=24, pady=18)
font = ("Segoe UI", 12)
tk.Label(win, font=font, justify="left", text=(
    "No celular: Depuração por Wi-Fi >\nParear o dispositivo com um código de pareamento\n\n"
    "Deixe aquela tela aberta e copie daqui:")).pack(anchor="w")

grid = tk.Frame(win)
grid.pack(anchor="w", pady=12)
address, code = tk.StringVar(value="192.168.0."), tk.StringVar()
for row, (label, var) in enumerate((("IP e porta", address), ("Código (6 dígitos)", code))):
    tk.Label(grid, text=label, font=font).grid(row=row, column=0, sticky="w", pady=5)
    tk.Entry(grid, textvariable=var, font=("Segoe UI", 15), width=20).grid(row=row, column=1, padx=12)
status = tk.Label(win, font=font, fg="#1868E2", justify="left", wraplength=420)
status.pack(anchor="w")


def say(text):
    win.after(0, lambda: status.config(text=text))


def pair(endpoint, digits):
    say("Pareando…")
    try:
        result = base.adb("pair", endpoint, digits)
    except Exception as e:  # timeout
        result = type(e).__name__
    ok = "Successfully paired" in result
    print("pair ok" if ok else f"pair failed: {result}", flush=True)
    if not ok:
        say("Não pareou. Confira porta e código (eles mudam a cada tentativa).")
        return
    for _ in range(20):
        target = next((v for (k, _n), v in list(services.found.items()) if k == base.CONNECT), None)
        if target:
            out = base.adb("connect", target)
            if "connected to" in out:
                print("connect:", out, flush=True)
                say("Conectado! Pode fechar.")
                win.after(1500, win.destroy)
                return
        time.sleep(1)
    say("Pareado, mas não conectou.")
    print("paired, no connection", flush=True)


def submit(*_):
    digits = "".join(c for c in code.get() if c.isdigit())
    endpoint = address.get().strip()
    if len(digits) != 6 or not endpoint.split(":")[-1].isdigit():
        status.config(text="Faltou porta ou código de 6 dígitos.")
        return
    threading.Thread(target=pair, args=(endpoint, digits), daemon=True).start()


def autofill():
    """The pairing screen advertises its address: fill it in when seen."""
    seen = next((v for (k, _n), v in list(services.found.items()) if k == base.PAIRING), None)
    if seen and address.get().endswith(":"):
        address.set(seen)
    win.after(500, autofill)


tk.Button(win, text="Parear", font=font, command=submit, bg="#2F8CFF", fg="white", padx=18).pack(anchor="e")
win.bind("<Return>", submit)
win.after(200, win.focus_force)
autofill()
win.mainloop()
zc.close()
print(base.adb("devices", "-l"), flush=True)
