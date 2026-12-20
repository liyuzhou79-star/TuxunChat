"""Bot account creation + QR pairing (bridge side).

Flow: generate identity -> sign up (synthetic mailbox, same rule
as the app) -> profiles row -> txbot_register_bot -> pair_create
-> QR code -> poll until the owner confirms in the app.
The pairing payload carries only a session id and a one-time
code; no password, key or token ever enters the QR code.
"""
import os
import re
import secrets
import string
import time

from . import crypto
from .api import ApiError, ServerNotReady, q
from .config import AUTH_EMAIL_DOMAIN, SCOPE_DM_AND_GROUP, SCOPE_DM_ONLY

PAIR_RE = re.compile(
    r"^tuxunchat://txbot/pair\?v=1&sid="
    r"([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})"
    r"&code=([0-9a-f]{64})$")


def build_pair_payload(sid: str, code: str) -> str:
    return "tuxunchat://txbot/pair?v=1&sid=%s&code=%s" % (sid, code)


def parse_pair_payload(text: str):
    match = PAIR_RE.match((text or "").strip())
    if not match:
        return None
    return match.group(1), match.group(2)


def _random_username() -> str:
    alphabet = string.ascii_lowercase + string.digits
    return "txbot_" + "".join(secrets.choice(alphabet) for _ in range(10))


def _random_password() -> str:
    return secrets.token_urlsafe(32)


def ensure_bot_account(api, state, cfg, log=print) -> dict:
    """Create the bot account once; afterwards sign in from state."""
    bot = state.bot
    if bot.get("username") and bot.get("password"):
        email = bot["username"] + "@" + AUTH_EMAIL_DOMAIN
        api.refresh_token = bot.get("refresh_token")
        if not api.refresh():
            api.sign_in(email, bot["password"])
        bot["refresh_token"] = api.refresh_token
        bot["bot_id"] = api.user_id or bot.get("bot_id")
        state.set_bot(bot)
        return bot

    username = _random_username()
    password = _random_password()
    public_key, secret_key = crypto.generate_keypair()
    email = username + "@" + AUTH_EMAIL_DOMAIN
    log("Creating bot account %s ..." % username)
    api.sign_up(email, password)
    if not api.access_token:
        # Email confirmation may be on; try signing in right away,
        # exactly like the app does.
        api.sign_in(email, password)
    bot_id = api.user_id
    if not bot_id:
        raise RuntimeError("sign-up returned no user id")
    try:
        api.insert("profiles", {
            "id": bot_id,
            "username": username,
            "display_name": cfg["bot_display_name"],
            "public_key": crypto.b64(public_key),
        })
    except ApiError as e:
        if e.code != "23505":  # duplicate profile row: resume path
            raise
    bot = {
        "bot_id": bot_id,
        "username": username,
        "password": password,
        "secret_key_b64": crypto.b64(secret_key),
        "public_key_b64": crypto.b64(public_key),
        "refresh_token": api.refresh_token,
    }
    state.set_bot(bot)
    log("Bot account ready. Public key fingerprint: %s"
        % crypto.fingerprint(public_key))
    return bot


def register_bot(api):
    """Register in txbot_bots (pending). Honest stop if not open."""
    try:
        return api.rpc("txbot_register_bot", {})
    except ServerNotReady:
        raise RuntimeError(
            "Server not ready: the TXBot schema (schema-v31) has not "
            "been run on the server yet. Ask the server owner to run "
            "it, then run pair again. Nothing was bound.")


def pair_once(api, cfg, log=print):
    """Create one pairing session; return (sid, payload, check_code).

    The requested scope rides in p_scope (schema-v32). If the
    server is still on the old pair_create signature, pairing
    fails honestly saying the server is one step behind -- the
    scope is never silently downgraded to owner_dm_only. The
    only retry without p_scope is when the user explicitly
    configured owner_dm_only, which is exactly what the old
    signature would grant anyway.
    """
    scope = cfg.get("reply_scope") or SCOPE_DM_AND_GROUP
    try:
        result = api.rpc("txbot_pair_create",
                         {"p_device_label": cfg["device_label"],
                          "p_scope": scope})
    except ServerNotReady:
        if scope != SCOPE_DM_ONLY:
            raise RuntimeError(
                "Server not ready: txbot_pair_create does not "
                "accept p_scope yet (schema-v32 has not been run "
                "on the server). Refusing to silently downgrade "
                "the requested scope %s; ask the server owner to "
                "run schema-v31 then schema-v32, then pair again. "
                "Nothing was bound." % scope)
        try:
            result = api.rpc("txbot_pair_create",
                             {"p_device_label": cfg["device_label"]})
        except ServerNotReady:
            raise RuntimeError(
                "Server not ready: the TXBot schema (schema-v31) "
                "has not been run on the server yet. Nothing was "
                "bound.")
    if isinstance(result, list):
        result = result[0] if result else {}
    sid, code = result.get("sid"), result.get("code")
    if not sid or not code:
        raise RuntimeError("pair_create returned no session")
    return sid, build_pair_payload(sid, code), result.get("check_code", "")


def write_qr_png(payload: str, path: str):
    import qrcode  # locked dependency; imported lazily for doctor
    img = qrcode.make(payload)
    img.save(path)
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass
    return path


def wait_for_pairing(api, state, cfg, log=print, timeout_seconds=1800):
    """Show QR codes (regenerating on expiry) until confirmed."""
    deadline = time.time() + timeout_seconds
    while time.time() < deadline:
        sid, payload, check_code = pair_once(api, cfg, log)
        qr_path = os.path.join(state.dir, "pair-qr.png")
        try:
            write_qr_png(payload, qr_path)
            log("QR code image: %s" % qr_path)
        except Exception as e:
            log("Could not write QR image (%s); use the payload text." % e)
        log("Pairing payload (valid 2 minutes):")
        log(payload)
        log("Check code (must match the app confirmation page): %s"
            % check_code)
        log("Requested scope: %s (the confirmation page must say "
            "the same; group @ is included only for "
            "owner_dm_and_group_mention)"
            % (cfg.get("reply_scope") or SCOPE_DM_AND_GROUP))
        log("Open TuxunChat > Discover > TXBot > Scan to bind, "
            "then confirm. Waiting ...")
        while time.time() < deadline:
            time.sleep(3)
            try:
                result = api.rpc("txbot_pair_poll", {"p_sid": sid})
            except ServerNotReady:
                raise RuntimeError(
                    "Server not ready: schema-v31 has not been run.")
            if isinstance(result, list):
                result = result[0] if result else {}
            status = result.get("status")
            if status == "confirmed":
                owner_id = result.get("owner_id")
                state.set_owner(owner_id)
                log("Bound. Owner id recorded; bridge may now run.")
                return owner_id
            if status in ("expired", "cancelled"):
                log("Pairing code %s; generating a fresh one." % status)
                break
    raise TimeoutError("pairing timed out; run pair again")
