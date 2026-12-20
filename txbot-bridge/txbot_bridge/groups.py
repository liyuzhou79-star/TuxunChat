"""Group membership + group-key sync (design card section 172.4).

The bot is an ordinary group member: it holds the group key and
can decrypt group messages, which is exactly why it only ever
answers an explicit @ and why losing the membership (removed,
unbound, deleted, owner changed) must drop the cached keys.

Server shapes (schema-v3/v6): group_members(group_id, user_id,
role, joined_at, muted_until), group_keys(group_id, user_id,
key_version, wrapped_key gw1, wrapped_by), group_messages(id,
group_id, sender_id, ciphertext gv1, msg_type, created_at,
recalled_at). Wrapped keys are opened with the wrapper's public
key from profiles; unwrapped keys live only in encrypted state.
"""
from datetime import datetime, timezone

from . import crypto, poller
from .api import q
from .config import SCOPE_DM_AND_GROUP


def group_scope_allowed(status: dict, cfg: dict) -> bool:
    """True only when BOTH server scope and local config allow groups.

    The server scope from txbot_self_status is authoritative: a
    binding confirmed under owner_dm_only stays DM-only even if
    this bridge's config asks for more (fail-closed, section
    172.0 -- widening scope needs a fresh owner confirmation).
    """
    if not status or status.get("status") != "active":
        return False
    if status.get("scope") != SCOPE_DM_AND_GROUP:
        return False
    return cfg.get("reply_scope") == SCOPE_DM_AND_GROUP


def fetch_memberships(api, bot_id: str) -> dict:
    """{group_id: {role, muted_until, joined_at}} for the bot."""
    rows = api.select(
        "group_members",
        "select=group_id,user_id,role,joined_at,muted_until"
        "&user_id=eq.%s" % q(bot_id)) or []
    out = {}
    for row in rows:
        out[row["group_id"]] = {
            "role": row.get("role") or "member",
            "muted_until": row.get("muted_until"),
            "joined_at": row.get("joined_at"),
        }
    return out


def fetch_membership(api, bot_id: str, group_id: str):
    """One membership row (pre-send recheck), or None if removed."""
    rows = api.select(
        "group_members",
        "select=group_id,user_id,role,joined_at,muted_until"
        "&user_id=eq.%s&group_id=eq.%s" % (q(bot_id), q(group_id))) or []
    if not rows:
        return None
    row = rows[0]
    return {"role": row.get("role") or "member",
            "muted_until": row.get("muted_until"),
            "joined_at": row.get("joined_at")}


def is_muted(member, now=None) -> bool:
    """True while muted_until is still in the future."""
    if not member:
        return True
    until = member.get("muted_until")
    if not until:
        return False
    try:
        parsed = datetime.fromisoformat(
            str(until).replace("Z", "+00:00"))
        if parsed.tzinfo is None:
            parsed = parsed.replace(tzinfo=timezone.utc)
    except ValueError:
        return True  # unparsable mute stamp: fail closed, stay silent
    return parsed > (now or datetime.now(timezone.utc))


def sync_memberships(api, state, bot_id: str, log=print) -> dict:
    """Diff server memberships against the local snapshot.

    Removed groups lose their cached key/cursor/snapshot at once.
    Newly joined groups get their cursor initialised to the
    newest existing row, so only @ messages after the join are
    ever answered. Returns {current, joined, left}.
    """
    current = fetch_memberships(api, bot_id)
    previous = state.groups
    joined = [gid for gid in current if gid not in previous]
    left = [gid for gid in previous if gid not in current]
    for gid in left:
        state.clear_group(gid)
        log("Removed from group %s; cached group key cleared." % gid)
    for gid in joined:
        cursor = poller.fetch_latest_group_cursor(api, gid)
        if cursor:
            state.set_group_cursor(gid, cursor[0], cursor[1])
        log("Joined group %s; answering @ messages from now on."
            % gid)
    state.set_groups(current)
    return {"current": current, "joined": joined, "left": left}


def sync_group_keys(api, state, bot_id: str, bot_secret: bytes,
                    group_ids=None, log=print) -> int:
    """Unwrap this bot's group_keys rows into encrypted state.

    Only rows addressed to the bot (user_id = bot) are read; each
    gw1 payload is opened with the wrapper's (wrapped_by) public
    key. Already-cached versions are skipped. Returns how many
    keys were newly cached. A row that will not unwrap is logged
    by group/version only -- never with key material.
    """
    query = ("select=group_id,user_id,key_version,wrapped_key,"
             "wrapped_by&user_id=eq.%s" % q(bot_id))
    if group_ids:
        query += "&group_id=in.(%s)" % ",".join(
            q(gid) for gid in group_ids)
    rows = api.select("group_keys", query) or []
    wanted = [row for row in rows
              if state.group_key(row["group_id"],
                                 int(row["key_version"])) is None]
    if not wanted:
        return 0
    wrapper_ids = sorted({row["wrapped_by"] for row in wanted})
    profiles = api.select(
        "profiles",
        "select=id,public_key&id=in.(%s)"
        % ",".join(q(pid) for pid in wrapper_ids)) or []
    public_keys = {}
    for profile in profiles:
        if profile.get("public_key"):
            try:
                public_keys[profile["id"]] = crypto.unb64(
                    profile["public_key"])
            except Exception:
                pass
    synced = 0
    for row in wanted:
        wrapper_public = public_keys.get(row["wrapped_by"])
        if not wrapper_public:
            log("Group %s key v%s: wrapper public key missing; "
                "will retry." % (row["group_id"], row["key_version"]))
            continue
        key = crypto.unwrap_group_key(
            row.get("wrapped_key") or "", bot_secret, wrapper_public)
        if key is None:
            log("Group %s key v%s: unwrap failed; will retry."
                % (row["group_id"], row["key_version"]))
            continue
        state.set_group_key(row["group_id"], int(row["key_version"]),
                            key)
        synced += 1
    return synced
