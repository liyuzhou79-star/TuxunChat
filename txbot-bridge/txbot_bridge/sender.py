"""Outbound send with a ledger: one reply per inbound batch.

The ledger entry (keyed by the inbound batch key, namespaced
dm/group) is written before the insert. If the insert response
is lost, the bridge reads back before deciding whether a retry
is safe -- DM by exact ciphertext, group by the client-minted
message uuid -- so a crash or a timeout never duplicates a reply.
"""
import uuid

from . import crypto
from .api import ApiError, q


def send_reply(api, state, bot_id, owner_id, bot_secret, owner_public,
               batch_key: str, reply_text: str) -> str:
    """Returns 'sent' or 'already-sent'."""
    entry = state.ledger_get(batch_key, namespace="dm")
    if entry and entry.get("status") == "sent":
        return "already-sent"
    if entry and entry.get("ciphertext"):
        ciphertext = entry["ciphertext"]
        if _already_on_server(api, bot_id, owner_id, ciphertext):
            entry["status"] = "sent"
            state.ledger_put(batch_key, entry, namespace="dm")
            return "already-sent"
    else:
        ciphertext = crypto.encrypt_text(
            crypto.encode_envelope(reply_text), bot_secret, owner_public)
        entry = {"status": "pending", "ciphertext": ciphertext,
                 "recipient": owner_id}
        state.ledger_put(batch_key, entry, namespace="dm")
    try:
        api.insert("messages", {
            "sender_id": bot_id,
            "recipient_id": owner_id,
            "ciphertext": ciphertext,
            "msg_type": "text",
        })
    except ApiError:
        if _already_on_server(api, bot_id, owner_id, ciphertext):
            entry["status"] = "sent"
            state.ledger_put(batch_key, entry, namespace="dm")
            return "already-sent"
        raise
    entry["status"] = "sent"
    state.ledger_put(batch_key, entry, namespace="dm")
    return "sent"


def _already_on_server(api, bot_id, owner_id, ciphertext) -> bool:
    try:
        rows = api.select(
            "messages",
            "select=id,ciphertext&sender_id=eq.%s&recipient_id=eq.%s"
            "&order=created_at.desc&limit=20"
            % (q(bot_id), q(owner_id))) or []
    except ApiError:
        return False
    return any(row.get("ciphertext") == ciphertext for row in rows)


def send_group_reply(api, state, bot_id, group_id, sender_id,
                     group_key, key_version, batch_key: str,
                     reply_text: str) -> str:
    """Reply in a group, @-mentioning the original sender.

    Ledger-first like the DM path, but stronger: the entry
    pre-writes a client-minted message uuid, the group id, the
    key version and the exact gv1 ciphertext before inserting
    into group_messages, and confirmation is a read-back by that
    uuid. A lost response therefore retries the very same row
    (same uuid, same ciphertext) and can never double-post.
    Returns 'sent' or 'already-sent'.
    """
    namespace = "group:%s" % group_id
    entry = state.ledger_get(batch_key, namespace=namespace)
    if entry and entry.get("status") == "sent":
        return "already-sent"
    if entry and entry.get("client_message_id") \
            and entry.get("ciphertext"):
        if _group_row_on_server(api, entry["client_message_id"],
                                entry["ciphertext"]):
            entry["status"] = "sent"
            state.ledger_put(batch_key, entry, namespace=namespace)
            return "already-sent"
    else:
        ciphertext = crypto.encrypt_group_text(
            crypto.encode_envelope(reply_text, mentions=[sender_id]),
            group_key, key_version)
        entry = {
            "status": "pending",
            "client_message_id": str(uuid.uuid4()),
            "group_id": group_id,
            "key_version": int(key_version),
            "ciphertext": ciphertext,
            "mentioned_sender_id": sender_id,
        }
        state.ledger_put(batch_key, entry, namespace=namespace)
    row = {
        "id": entry["client_message_id"],
        "group_id": group_id,
        "sender_id": bot_id,
        "ciphertext": entry["ciphertext"],
        "msg_type": "text",
    }
    try:
        api.insert("group_messages", row)
    except ApiError:
        # Lost response or a retry of a row that already landed
        # (primary-key conflict): the read-back by uuid decides.
        if _group_row_on_server(api, entry["client_message_id"],
                                entry["ciphertext"]):
            entry["status"] = "sent"
            state.ledger_put(batch_key, entry, namespace=namespace)
            return "already-sent"
        raise
    if not _group_row_on_server(api, entry["client_message_id"],
                                entry["ciphertext"]):
        # Insert claimed success but the row is not readable yet;
        # keep the pending entry so the retry reuses the uuid.
        raise ApiError(0, "group reply not confirmed by read-back")
    entry["status"] = "sent"
    state.ledger_put(batch_key, entry, namespace=namespace)
    return "sent"


def _group_row_on_server(api, message_id, ciphertext) -> bool:
    try:
        rows = api.select(
            "group_messages",
            "select=id,ciphertext&id=eq.%s" % q(message_id)) or []
    except ApiError:
        return False
    return any(row.get("id") == message_id
               and row.get("ciphertext") == ciphertext
               for row in rows)
