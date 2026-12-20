"""Encrypted local state: credentials, cursors, dedupe, ledger.

Group state (design card section 172.4) lives under three extra
keys, all defaulting to empty so a pre-group state file loads
unchanged: ``group_keys`` {group_id: {key_version: b64 key}},
``group_cursors`` {group_id: [created_at, message_id]} and
``groups`` {group_id: membership snapshot}. Cached group keys
are inside the same SecretBox-encrypted blob as everything else;
they are never written anywhere in plaintext.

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
import base64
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

    # Dedupe and ledger keys are namespaced ("dm:<id>",
    # "group:<group_id>:<id>") so a DM message id can never
    # collide with a group message id. Entries written by the
    # DM-only version are bare ids and still count as DM entries.
    @staticmethod
    def _ns_key(namespace: str, key: str) -> str:
        return "%s:%s" % (namespace, key)

    def seen_ids(self, namespace: str = "dm"):
        prefix = namespace + ":"
        out = set()
        for item in self.data.get("seen") or []:
            if item.startswith(prefix):
                out.add(item[len(prefix):])
            elif namespace == "dm" and ":" not in item:
                out.add(item)  # legacy bare DM id
        return out

    def mark_seen(self, ids, namespace: str = "dm"):
        current = list(self.data.get("seen") or [])
        known = set(current)
        for item in ids:
            key = self._ns_key(namespace, str(item))
            if key not in known:
                current.append(key)
                known.add(key)
        # Keep the dedupe window bounded; the cursor is the real gate.
        self.data["seen"] = current[-4000:]
        self.save()

    def ledger(self) -> dict:
        """namespaced batch key -> {status, ciphertext, ...}."""
        return self.data.setdefault("ledger", {})

    def ledger_get(self, key: str, namespace: str = "dm"):
        ledger = self.ledger()
        entry = ledger.get(self._ns_key(namespace, key))
        if entry is None and namespace == "dm":
            entry = ledger.get(key)  # legacy bare DM key
        return entry

    def ledger_put(self, key: str, entry: dict,
                   namespace: str = "dm"):
        self.ledger()[self._ns_key(namespace, key)] = entry
        self.save()

    # -- group state (section 172.4) -----------------------------------
    @property
    def groups(self) -> dict:
        """Membership snapshot {group_id: {role, muted_until, ...}}."""
        groups = self.data.get("groups")
        return groups if isinstance(groups, dict) else {}

    def set_groups(self, groups: dict):
        self.data["groups"] = dict(groups)
        self.save()

    @property
    def group_keys(self) -> dict:
        """{group_id: {key_version_str: base64 group key}}."""
        keys = self.data.get("group_keys")
        return keys if isinstance(keys, dict) else {}

    def group_key(self, group_id: str, key_version: int):
        """Cached group key bytes for one version, or None."""
        encoded = (self.group_keys.get(group_id) or {}).get(
            str(int(key_version)))
        if not encoded:
            return None
        try:
            key = base64.b64decode(encoded.encode("ascii"),
                                   validate=True)
        except Exception:
            return None
        return key if len(key) == 32 else None

    def group_keys_for(self, group_id: str) -> dict:
        """{key_version_int: key bytes} for every cached version."""
        out = {}
        for version in (self.group_keys.get(group_id) or {}):
            try:
                version_int = int(version)
            except (TypeError, ValueError):
                continue
            key = self.group_key(group_id, version_int)
            if key is not None:
                out[version_int] = key
        return out

    def latest_group_key(self, group_id: str):
        """(key_version, key bytes) of the newest cached key."""
        keys = self.group_keys_for(group_id)
        if not keys:
            return None
        version = max(keys)
        return version, keys[version]

    def set_group_key(self, group_id: str, key_version: int,
                      key: bytes):
        all_keys = dict(self.group_keys)
        per_group = dict(all_keys.get(group_id) or {})
        per_group[str(int(key_version))] = base64.b64encode(
            key).decode("ascii")
        all_keys[group_id] = per_group
        self.data["group_keys"] = all_keys
        self.save()

    @property
    def group_cursors(self) -> dict:
        cursors = self.data.get("group_cursors")
        return cursors if isinstance(cursors, dict) else {}

    def group_cursor(self, group_id: str):
        """(created_at_iso, message_id) for one group, or None."""
        cur = self.group_cursors.get(group_id)
        return tuple(cur) if cur else None

    def set_group_cursor(self, group_id: str, created_at: str,
                         message_id: str):
        cursors = dict(self.group_cursors)
        cursors[group_id] = [created_at, message_id]
        self.data["group_cursors"] = cursors
        self.save()

    def clear_group(self, group_id: str):
        """Forget one group entirely: keys, cursor, snapshot.

        Used when the bot is removed from a group -- the cached
        group key must not outlive the membership.
        """
        keys = dict(self.group_keys)
        keys.pop(group_id, None)
        self.data["group_keys"] = keys
        cursors = dict(self.group_cursors)
        cursors.pop(group_id, None)
        self.data["group_cursors"] = cursors
        groups = dict(self.groups)
        groups.pop(group_id, None)
        self.data["groups"] = groups
        self.save()

    def clear_all_group_keys(self):
        """Forget every group key, cursor and snapshot at once.

        Used before stopping on unbind / delete / owner change:
        the bridge must not keep decrypting group traffic for a
        binding that no longer exists. Pausing does NOT call
        this -- a paused binding keeps its keys and resumes.
        """
        self.data["group_keys"] = {}
        self.data["group_cursors"] = {}
        self.data["groups"] = {}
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
