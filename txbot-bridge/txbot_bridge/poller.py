"""Inbound polling: owner DM only, fail-closed, deduped, merged."""
from . import crypto
from .api import q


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
