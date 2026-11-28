#!/usr/bin/env python3
"""Build a signed APK using the owner's single protected repository secret.
The key and passwords are never written to the repository or uploaded as artifacts."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

CERT_SHA256 = "25b82204e9eafe0fcfde800e2c01f6d561401379d3bff5bb561bdada2ebd6b15"

def output(value):
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
        f.write(f"signed={value}\n")

def main():
    raw = os.environ.pop("CHANTI_SIGNING_BUNDLE", "")
    if not raw:
        print("Signing secret not configured; debug artifact only.")
        output("false")
        return
    try:
        bundle = json.loads(raw)
        encoded = bundle["keystoreBase64"]
        store_password = bundle["storePassword"]
        alias = bundle["keyAlias"]
        key_password = bundle["keyPassword"]
        if not all(isinstance(x, str) and x for x in
                   (encoded, store_password, alias, key_password)):
            raise ValueError()
        if alias != "chanti-release" or not all(
                re.fullmatch(r"[A-Za-z0-9_-]{24,128}", x)
                for x in (store_password, key_password)):
            raise ValueError()
        key = base64.b64decode(encoded, validate=True)
        if not 100 <= len(key) <= 40000:
            raise ValueError()
    except (ValueError, KeyError, TypeError):
        raise SystemExit("Invalid signing secret format") from None
    # Mask extracted fields as well as the original GitHub secret.
    for value in (encoded, store_password, key_password):
        print(f"::add-mask::{value}", flush=True)
    with tempfile.TemporaryDirectory(prefix="chanti-sign-", dir=os.environ.get("RUNNER_TEMP")) as d:
        path = Path(d) / "release.p12"
        path.write_bytes(key)
        path.chmod(0o600)
        env = dict(os.environ, CHANTI_KEYSTORE_PATH=str(path),
                   CHANTI_KEYSTORE_PASSWORD=store_password, CHANTI_KEY_ALIAS=alias,
                   CHANTI_KEY_PASSWORD=key_password)
        cert = subprocess.run(
            ["keytool", "-exportcert", "-alias", alias, "-keystore", str(path),
             "-storetype", "PKCS12", "-storepass:env", "CHANTI_KEYSTORE_PASSWORD"],
            env=env, check=True, stdout=subprocess.PIPE).stdout
        if hashlib.sha256(cert).hexdigest() != CERT_SHA256:
            raise SystemExit("Unexpected signing certificate; refusing to build.")
        subprocess.run(["gradle", "--no-daemon", "testReleaseUnitTest", "assembleRelease"],
                       env=env, check=True)
        apk = Path("app/build/outputs/apk/release/app-release.apk")
        sdk = Path(os.environ["ANDROID_HOME"])
        verify = subprocess.run(
            [str(sdk / "build-tools/35.0.0/apksigner"), "verify", "--print-certs", str(apk)],
            check=True, text=True, stdout=subprocess.PIPE).stdout
        digests = re.findall(r"certificate SHA-256 digest:\s*([0-9a-fA-F]+)", verify)
        if [d.lower() for d in digests] != [CERT_SHA256]:
            raise SystemExit("APK signature does not match the pinned release certificate")
        print("Verified release signing certificate SHA-256:", CERT_SHA256)
        output("true")

if __name__ == "__main__":
    main()
