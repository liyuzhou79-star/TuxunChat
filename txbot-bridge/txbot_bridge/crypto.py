"""E2EE formats aligned with the TuxunChat Android app (MessageCrypto.kt).

Wire formats (standard Base64 everywhere):
  1:1 text   v1:<b64 nonce 24B>:<b64 crypto_box_easy ciphertext>
  group key  gw1:<b64 nonce>:<b64 crypto_box wrapped 32B key>
  group text gv1:<key_version>:<b64 nonce>:<b64 secretbox ciphertext>
Text envelope: bare plaintext, or env2:<json> with body "b",
mentions "m", mention-all "ma" and kind "k" (same shape as
TextEnvelope.kt). Group replies only trigger on an explicit "m"
mention of the bot; "ma" (@everyone) never triggers a reply.
"""
import base64
import hashlib
import json

from nacl.public import Box, PrivateKey, PublicKey
from nacl.secret import SecretBox
from nacl.utils import random as nacl_random

NONCE_BYTES = 24


def b64(data: bytes) -> str:
    return base64.b64encode(data).decode("ascii")


def unb64(text: str) -> bytes:
    return base64.b64decode(text.encode("ascii"), validate=True)


def generate_keypair():
    """Return (public_key_bytes, secret_key_bytes)."""
    sk = PrivateKey.generate()
    return bytes(sk.public_key), bytes(sk)


def public_from_secret(secret: bytes) -> bytes:
    return bytes(PrivateKey(secret).public_key)


def fingerprint(public_key: bytes) -> str:
    """Short fingerprint shown on the pairing confirmation page."""
    return hashlib.sha256(public_key).hexdigest()[:12].upper()


def encrypt_text(plain: str, my_secret: bytes, their_public: bytes,
                 nonce: bytes = None) -> str:
    box = Box(PrivateKey(my_secret), PublicKey(their_public))
    nonce = nonce or nacl_random(NONCE_BYTES)
    enc = box.encrypt(plain.encode("utf-8"), nonce)
    return "v1:" + b64(nonce) + ":" + b64(enc.ciphertext)


def decrypt_text(payload: str, my_secret: bytes, their_public: bytes):
    """Plaintext string, or None when malformed / wrong key."""
    try:
        parts = payload.strip().split(":")
        if len(parts) != 3 or parts[0] != "v1":
            return None
        nonce, cipher = unb64(parts[1]), unb64(parts[2])
        if len(nonce) != NONCE_BYTES or len(cipher) < 16:
            return None
        box = Box(PrivateKey(my_secret), PublicKey(their_public))
        return box.decrypt(cipher, nonce).decode("utf-8")
    except Exception:
        return None


def wrap_group_key(group_key: bytes, my_secret: bytes,
                   their_public: bytes, nonce: bytes = None) -> str:
    box = Box(PrivateKey(my_secret), PublicKey(their_public))
    nonce = nonce or nacl_random(NONCE_BYTES)
    enc = box.encrypt(group_key, nonce)
    return "gw1:" + b64(nonce) + ":" + b64(enc.ciphertext)


def unwrap_group_key(payload: str, my_secret: bytes, wrapper_public: bytes):
    try:
        parts = payload.strip().split(":")
        if len(parts) != 3 or parts[0] != "gw1":
            return None
        nonce, wrapped = unb64(parts[1]), unb64(parts[2])
        if len(nonce) != NONCE_BYTES or len(wrapped) != 48:
            return None
        box = Box(PrivateKey(my_secret), PublicKey(wrapper_public))
        key = box.decrypt(wrapped, nonce)
        return key if len(key) == 32 else None
    except Exception:
        return None


def encrypt_group_text(plain: str, group_key: bytes, key_version: int,
                       nonce: bytes = None) -> str:
    nonce = nonce or nacl_random(NONCE_BYTES)
    enc = SecretBox(group_key).encrypt(plain.encode("utf-8"), nonce)
    return "gv1:%d:%s:%s" % (key_version, b64(nonce), b64(enc.ciphertext))


def parse_group_version(payload: str):
    """Key version of a gv1 payload, or None when not gv1-shaped.

    The poller uses this to look the right cached group key up
    before attempting decryption; a missing version means the
    group cursor must wait for a key sync instead of skipping.
    """
    try:
        parts = (payload or "").strip().split(":")
        if len(parts) != 4 or parts[0] != "gv1":
            return None
        version = int(parts[1])
        return version if version >= 1 else None
    except Exception:
        return None


def decrypt_group_text(payload: str, group_key: bytes):
    try:
        parts = payload.strip().split(":")
        if len(parts) != 4 or parts[0] != "gv1":
            return None
        if int(parts[1]) < 1:
            return None
        nonce, cipher = unb64(parts[2]), unb64(parts[3])
        if len(nonce) != NONCE_BYTES or len(cipher) < 16:
            return None
        return SecretBox(group_key).decrypt(cipher, nonce).decode("utf-8")
    except Exception:
        return None


def encode_envelope(body: str, mentions=None, mention_all=False,
                    kind=None) -> str:
    """Bare text stays bare (legacy shape); mentions ride in env2."""
    if not mentions and not mention_all and not kind:
        return body
    obj = {"b": body, "m": list(mentions or [])}
    if mention_all:
        obj["ma"] = True
    if kind:
        obj["k"] = kind
    return "env2:" + json.dumps(
        obj, ensure_ascii=False, separators=(",", ":"))


def decode_envelope_full(plain: str) -> dict:
    """Decode env2 keeping m / ma / kind.

    Returns {body, mentions, mention_all, kind}. Anything
    unparsable is treated as a bare body with no mentions, so a
    malformed envelope can never fake an @ of the bot.
    """
    result = {"body": plain, "mentions": [], "mention_all": False,
              "kind": None}
    if plain.startswith("env2:"):
        try:
            obj = json.loads(plain[5:])
            if isinstance(obj, dict) and isinstance(obj.get("b"), str):
                mentions = obj.get("m") or []
                if not isinstance(mentions, list):
                    mentions = []
                kind = obj.get("k")
                result = {
                    "body": obj["b"],
                    "mentions": [str(x) for x in mentions],
                    "mention_all": obj.get("ma") is True,
                    "kind": kind if isinstance(kind, str) and kind
                    else None,
                }
        except Exception:
            pass
    return result


def decode_envelope(plain: str):
    """Return (body, mentions, kind). Anything unparsable is body."""
    env = decode_envelope_full(plain)
    return env["body"], env["mentions"], env["kind"]
