"""Encrypted local state: credentials, cursor, dedupe, send ledger.

Layout inside the state directory (0700):
  master.key   32 random bytes, 0600, created on first run
  state.enc    SecretBox(master.key) over the JSON state, 0600
  pending.json in-flight batch for the AI adapter, 0600
               (contains decrypted owner text; deleted on commit)

The master key never leaves this machine. If the machine is
compromised, an attacker can impersonate the bot and read
messages sent to the bot -- that boundary is stated in the
README. They still cannot read the owner's chats with others.
"""
import json
import os

from nacl.secret import SecretBox
from nacl.utils import random as nacl_random


def _ensure_dir(path: str):
    os.makedirs(path, exist_ok=True)
    try:
        os.chmod(path, 0o700)
    except OSError:
        pass


def _write_private(path: str, data: bytes):
    tmp = path + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    try:
        os.write(fd, data)
    finally:
        os.close(fd)
    os.replace(tmp, path)
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass


class State:
    def __init__(self, state_dir: str):
        self.dir = state_dir
        _ensure_dir(state_dir)
        self._key_path = os.path.join(state_dir, "master.key")
        self._state_path = os.path.join(state_dir, "state.enc")
        self.pending_path = os.path.join(state_dir, "pending.json")
        if os.path.exists(self._key_path):
            with open(self._key_path, "rb") as fh:
                master = fh.read()
            if len(master) != 32:
                raise RuntimeError("master.key is damaged; refusing to run")
        else:
            master = nacl_random(32)
            _write_private(self._key_path, master)
        self._box = SecretBox(master)
        self.data = self._load()

    def _load(self) -> dict:
        if not os.path.exists(self._state_path):
            return {}
        with open(self._state_path, "rb") as fh:
            blob = fh.read()
        plain = self._box.decrypt(blob)  # raises on tamper: fail closed
        data = json.loads(plain.decode("utf-8"))
        if not isinstance(data, dict):
            raise RuntimeError("state is damaged; refusing to run")
        return data

    def save(self):
        plain = json.dumps(self.data, ensure_ascii=False).encode("utf-8")
        _write_private(self._state_path, self._box.encrypt(plain))

    # -- typed helpers -------------------------------------------------
    @property
    def bot(self) -> dict:
        return self.data.get("bot") or {}

    def set_bot(self, bot: dict):
        self.data["bot"] = bot
        self.save()

    @property
    def owner_id(self):
        return self.data.get("owner_id")

    def set_owner(self, owner_id):
        self.data["owner_id"] = owner_id
        self.save()

    @property
    def cursor(self):
        """(created_at_iso, message_id) of the last committed row."""
        cur = self.data.get("cursor")
        return tuple(cur) if cur else None

    def set_cursor(self, created_at: str, message_id: str):
        self.data["cursor"] = [created_at, message_id]
        self.save()

    def seen_ids(self):
        return set(self.data.get("seen") or [])

    def mark_seen(self, ids):
        seen = list(self.seen_ids() | set(ids))
        # Keep the dedupe window bounded; the cursor is the real gate.
        self.data["seen"] = seen[-2000:]
        self.save()

    def ledger(self) -> dict:
        """inbound batch key -> {status, ciphertext, recipient}."""
        return self.data.setdefault("ledger", {})

    def ledger_put(self, key: str, entry: dict):
        self.ledger()[key] = entry
        self.save()

    # -- pending batch (poll -> pending -> wake -> send -> commit) -----
    def write_pending(self, batch: dict):
        _write_private(self.pending_path,
                       json.dumps(batch, ensure_ascii=False).encode())

    def read_pending(self):
        if not os.path.exists(self.pending_path):
            return None
        with open(self.pending_path, "rb") as fh:
            return json.loads(fh.read().decode("utf-8"))

    def clear_pending(self):
        try:
            os.remove(self.pending_path)
        except OSError:
            pass
