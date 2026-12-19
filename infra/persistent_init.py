"""Generate local credentials without replacing an existing deployment."""

import base64
import secrets
from pathlib import Path

from cryptography.hazmat.primitives import serialization as pem
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

key = Ed25519PrivateKey.generate()
values = {
    name: secrets.token_hex(32)
    for name in ("PG_SECRET", "CACHE_SECRET", "OBJECT_SECRET")
}
values["MASTER_KEY"] = base64.b64encode(secrets.token_bytes(32)).decode()
values["SIGNING_KEY"] = (
    key.private_bytes(pem.Encoding.PEM, pem.PrivateFormat.PKCS8, pem.NoEncryption())
    .decode()
    .replace("\n", r"\n")
)
values["VERIFY_KEY"] = (
    key.public_key()
    .public_bytes(pem.Encoding.PEM, pem.PublicFormat.SubjectPublicKeyInfo)
    .decode()
    .replace("\n", r"\n")
)
with Path(__file__).with_name(".env.persistent").open("x", encoding="ascii") as target:
    for name, value in values.items():
        print(f"{name}='{value}'", file=target)
