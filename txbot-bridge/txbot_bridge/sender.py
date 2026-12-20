"""Outbound send with a ledger: one reply per inbound batch.

The ledger entry (keyed by the inbound batch key) is written
before the insert. If the insert response is lost, the bridge
reads back its own recent rows and matches the exact ciphertext
before deciding whether a retry is safe -- so a crash or a
timeout never produces a duplicate reply.
"""
from . import crypto
from .api import ApiError, q


def send_reply(api, state, bot_id, owner_id, bot_secret, owner_public,
               batch_key: str, reply_text: str) -> str:
    """Returns 'sent' or 'already-sent'."""
    ledger = state.ledger()
    entry = ledger.get(batch_key)
    if entry and entry.get("status") == "sent":
        return "already-sent"
    if entry and entry.get("ciphertext"):
        ciphertext = entry["ciphertext"]
        if _already_on_server(api, bot_id, owner_id, ciphertext):
            entry["status"] = "sent"
            state.ledger_put(batch_key, entry)
            return "already-sent"
    else:
        ciphertext = crypto.encrypt_text(
            crypto.encode_envelope(reply_text), bot_secret, owner_public)
        entry = {"status": "pending", "ciphertext": ciphertext,
                 "recipient": owner_id}
        state.ledger_put(batch_key, entry)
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
            state.ledger_put(batch_key, entry)
            return "already-sent"
        raise
    entry["status"] = "sent"
    state.ledger_put(batch_key, entry)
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
