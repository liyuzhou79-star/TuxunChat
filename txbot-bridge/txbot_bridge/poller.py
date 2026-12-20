"""Inbound polling: owner DM + group @, fail-closed, deduped.

Group rule (design card section 172.4): a group message reaches
the AI only when its env2 mentions explicitly contain the bot
id. @everyone ("ma") never triggers, non-@ plaintext is dropped
in memory and never written to disk, and a message whose group
key version is not cached yet blocks that group's cursor (so
the @ is not lost) until the backlog cap forces a logged skip.
"""
import re

from . import crypto
from .api import q

GROUP_FETCH_LIMIT = 100


def fetch_new_messages(api, bot_id: str, cursor, limit=100):
    """Rows addressed to the bot after the (created_at, id) cursor."""
    query = ("select=id,sender_id,recipient_id,ciphertext,msg_type,"
            "created_at&recipient_id=eq.%s&order=created_at.asc,id.asc"
            "&limit=%d" % (q(bot_id), limit))
    if cursor:
        created_at, message_id = cursor
        query += ("&or=(created_at.gt.%s,and(created_at.eq.%s,"
                  "id.gt.%s))" % (q(created_at), q(created_at),
                                  q(message_id)))
    rows = api.select("messages", query) or []
    return rows


def owner_profile(api, owner_id: str):
    rows = api.select(
        "profiles",
        "select=id,username,display_name,public_key&id=eq.%s"
        % q(owner_id)) or []
    return rows[0] if rows else None


def build_batch(rows, owner_id, bot_secret, owner_public, seen,
                max_input_chars=4000):
    """Filter + decrypt + merge one poll into an adapter batch.

    Fail-closed: without a bound owner nothing is forwarded.
    Non-owner rows, non-text rows, undecryptable rows and system
    kinds (transfers, packets, pats, ...) never reach the AI.
    Returns (batch_or_None, last_cursor_or_None, handled_ids).
    """
    if not owner_id or not owner_public:
        return None, None, []
    items = []
    handled = []
    last_cursor = None
    for row in rows:
        last_cursor = (row["created_at"], row["id"])
        handled.append(row["id"])
        if row["id"] in seen:
            continue
        if row.get("sender_id") != owner_id:
            continue
        if row.get("msg_type") != "text":
            continue
        plain = crypto.decrypt_text(
            row.get("ciphertext") or "", bot_secret, owner_public)
        if plain is None:
            continue
        body, mentions, kind = crypto.decode_envelope(plain)
        if kind is not None:
            continue
        body = body.strip()
        if not body:
            continue
        items.append({"id": row["id"], "text": body[:max_input_chars],
                      "created_at": row["created_at"]})
    if not items:
        return None, last_cursor, handled
    merged = "\n".join(item["text"] for item in items)
    batch = {
        "batch_key": items[-1]["id"],
        "conversation": "owner_dm",
        "sender_id": owner_id,
        "messages": items,
        "text": merged[:max_input_chars],
        "mentioned": True,
    }
    return batch, last_cursor, handled


def fetch_group_messages(api, group_id: str, cursor,
                         limit=GROUP_FETCH_LIMIT):
    """Group rows after the group's own (created_at, id) cursor."""
    query = ("select=id,group_id,sender_id,ciphertext,msg_type,"
             "created_at,recalled_at&group_id=eq.%s"
             "&order=created_at.asc,id.asc&limit=%d"
             % (q(group_id), limit))
    if cursor:
        created_at, message_id = cursor
        query += ("&or=(created_at.gt.%s,and(created_at.eq.%s,"
                  "id.gt.%s))" % (q(created_at), q(created_at),
                                  q(message_id)))
    return api.select("group_messages", query) or []


def fetch_latest_group_cursor(api, group_id: str):
    """(created_at, id) of the newest group row, or None.

    A newly joined group starts here: only @ messages after the
    join moment are answered, never the pre-join history.
    """
    rows = api.select(
        "group_messages",
        "select=id,created_at&group_id=eq.%s"
        "&order=created_at.desc,id.desc&limit=1" % q(group_id)) or []
    if not rows:
        return None
    return rows[0]["created_at"], rows[0]["id"]


def group_batch_key(group_id: str, sender_id: str,
                    last_message_id: str) -> str:
    """Globally unique, filename-safe batch key for one group batch."""
    raw = "group-%s-%s-%s" % (group_id, sender_id, last_message_id)
    return re.sub(r"[^A-Za-z0-9._-]", "-", raw)


def build_group_batches(rows, *, bot_id, group_id, group_keys, seen,
                        max_input_chars=4000, skip_missing_key=False):
    """Filter one group's rows into per-sender @ batches.

    ``group_keys`` maps key_version -> key bytes. Returns a dict:
      batches        list of adapter batches (one per sender)
      last_cursor    cursor to commit, or None to keep the old one
      handled_ids    row ids consumed (mark seen, namespaced)
      blocked_version  key version we are missing, or None; when
                     set, the cursor stops before that row and
                     later rows are left for the next round
      skipped_missing  rows skipped for a missing key (only when
                     skip_missing_key, i.e. backlog cap reached)
    """
    result = {"batches": [], "last_cursor": None, "handled_ids": [],
              "blocked_version": None, "skipped_missing": 0}
    if not bot_id or not group_id:
        return result
    per_sender = {}
    order = []
    for row in rows:
        row_cursor = (row["created_at"], row["id"])
        if row["id"] in seen:
            result["handled_ids"].append(row["id"])
            result["last_cursor"] = row_cursor
            continue
        if row.get("sender_id") == bot_id:
            result["handled_ids"].append(row["id"])
            result["last_cursor"] = row_cursor
            continue
        if row.get("msg_type") != "text" or row.get("recalled_at"):
            result["handled_ids"].append(row["id"])
            result["last_cursor"] = row_cursor
            continue
        version = crypto.parse_group_version(row.get("ciphertext") or "")
        if version is None:
            # Not gv1 text (image payload, legacy junk): not ours.
            result["handled_ids"].append(row["id"])
            result["last_cursor"] = row_cursor
            continue
        key = (group_keys or {}).get(version)
        if key is None:
            if not skip_missing_key:
                result["blocked_version"] = version
                break
            result["skipped_missing"] += 1
            result["handled_ids"].append(row["id"])
            result["last_cursor"] = row_cursor
            continue
        plain = crypto.decrypt_group_text(row["ciphertext"], key)
        result["handled_ids"].append(row["id"])
        result["last_cursor"] = row_cursor
        if plain is None:
            continue
        env = crypto.decode_envelope_full(plain)
        if env["kind"]:
            continue  # system kinds (botjoin, pat, mute, ...) never reply
        if bot_id not in env["mentions"]:
            # Includes mention_all-only rows: @everyone is not an
            # @ of the bot. Plaintext dies here, never persisted.
            continue
        body = env["body"].strip()
        if not body:
            continue
        sender_id = row.get("sender_id")
        if sender_id not in per_sender:
            per_sender[sender_id] = []
            order.append(sender_id)
        per_sender[sender_id].append({
            "id": row["id"], "text": body[:max_input_chars],
            "created_at": row["created_at"]})
    for sender_id in order:
        items = per_sender[sender_id]
        merged = "\n".join(item["text"] for item in items)
        result["batches"].append({
            "batch_key": group_batch_key(group_id, sender_id,
                                         items[-1]["id"]),
            "conversation": "group",
            "group_id": group_id,
            "sender_id": sender_id,
            "messages": items,
            "text": merged[:max_input_chars],
            "mentioned": True,
        })
    return result
