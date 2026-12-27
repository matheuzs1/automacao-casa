"""Raw Gree V2 (GCM) protocol probe: bind + full status, prints every packet."""
import base64, json, socket, sys
from Crypto.Cipher import AES

IP, MAC = "192.168.0.50", "aabbccddeeff"
GEN = b"{yxAHAY_Lm6pbC/<"
NONCE = bytes.fromhex("5440784449675a516c5e6313")
AAD = b"qualcomm-test"

def enc(key, obj):
    c = AES.new(key, AES.MODE_GCM, nonce=NONCE); c.update(AAD)
    ct, tag = c.encrypt_and_digest(json.dumps(obj, separators=(",", ":")).encode())
    return base64.b64encode(ct).decode(), base64.b64encode(tag).decode()

def dec(key, pack, tag):
    c = AES.new(key, AES.MODE_GCM, nonce=NONCE); c.update(AAD)
    return json.loads(c.decrypt_and_verify(base64.b64decode(pack), base64.b64decode(tag)))

def send(key, payload, i=0):
    pack, tag = enc(key, payload)
    msg = {"cid": "app", "i": i, "t": "pack", "uid": 0, "tcid": MAC, "pack": pack, "tag": tag}
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.settimeout(3)
    s.sendto(json.dumps(msg).encode(), (IP, 7000))
    raw, _ = s.recvfrom(65535)
    outer = json.loads(raw)
    print("OUTER:", {k: v for k, v in outer.items() if k not in ("pack",)})
    return dec(key, outer["pack"], outer.get("tag"))

bind = send(GEN, {"cid": MAC, "mac": MAC, "t": "bind", "uid": 0}, i=1)
print("BIND:", bind)
key = bind["key"].encode()
cols = ["Pow","Mod","SetTem","TemSen","TemUn","TemRec","WdSpd","Air","Blo","Health","SwhSlp",
        "Lig","SwingLfRig","SwUpDn","Quiet","Tur","StHt","SvSt","HeatCoolType","hid","Dmod","Dwet","DwatSen","Buzzer_ON_OFF","AntiDirectBlow","LigSen","time"]
st = send(key, {"cols": cols, "mac": MAC, "t": "status"})
print("STATUS:", dict(zip(st["cols"], st["dat"])))
