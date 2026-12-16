#!/usr/bin/env python3
import hashlib, os, subprocess, urllib.request, json, base64
from Crypto.Cipher import AES
import brotli

PIN = "316311310"
API = "https://api.github.com/repos/xycvip/HongGuoAPI/contents/"
TOKEN = os.environ.get("GITHUB_TOKEN", "")

def fetch(path):
    req = urllib.request.Request(
        API + path,
        headers={"Authorization": "Bearer " + TOKEN, "Accept": "application/vnd.github+json", "User-Agent": "curl/8"},
    )
    with urllib.request.urlopen(req, timeout=60) as r:
        data = json.loads(r.read().decode("utf-8"))
    return base64.b64decode(data["content"])

manifest = json.loads(fetch("index.json").decode("utf-8"))
print("=== index.json ===")
print(json.dumps(manifest, ensure_ascii=False, indent=2))

script = manifest.get("script", {})
path = script.get("path", "output/main.br")
print("\n=== script path:", path, "===")
blob = fetch(path)
print("downloaded bytes:", len(blob), "expected:", script.get("size"))
print("cipherSha256 actual:", hashlib.sha256(blob).hexdigest())
print("cipherSha256 expect:", script.get("cipherSha256"))

assert blob[:4] == b"HGJS", "magic mismatch: %r" % blob[:4]
assert blob[4] == 1, "format version mismatch"
iv = blob[5:21]
ciphertext = blob[21:]
key = hashlib.sha256(PIN.encode("utf-8")).digest()
plain = AES.new(key, AES.MODE_CBC, iv).decrypt(ciphertext)
pad = plain[-1]
if 1 <= pad <= 16:
    plain = plain[:-pad]
js = brotli.decompress(plain)
print("plain bytes:", len(js))
print("plainSha256 actual:", hashlib.sha256(js).hexdigest())
print("plainSha256 expect:", script.get("plainSha256"))

out = "/root/.codebuddy/artifact/main_decrypted.js"
with open(out, "wb") as f:
    f.write(js)
print("saved to:", out)
