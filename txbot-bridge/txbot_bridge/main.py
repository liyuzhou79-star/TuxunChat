"""TXBot bridge CLI: check-env / pair / run / status / doctor.

Run loop (design card section 172.4): every round re-checks the
server binding status first, then processes owner DM and group
@ batches serially. Paused stops reading and replying but keeps
cached group keys; revoked / deleted / owner mismatch clears
every cached group key before stopping. Group replies need the
server scope owner_dm_and_group_mention -- an old owner_dm_only
binding stays DM-only until the owner re-confirms by QR scan.
"""
import argparse
import os
import sys
import time

from . import crypto, groups, health, pairing, poller, sender
from .adapters import command as command_adapter
from .adapters import file_inbox as file_adapter
from .api import ApiError, ServerNotReady, Supabase
from .config import SCOPE_DM_AND_GROUP, load_config
from .state import State

STOP_STATUSES = ("revoked", "deleted", "disabled", "unregistered")


def _api(cfg):
    return Supabase(cfg["supabase_url"], cfg["publishable_key"])


def cmd_check_env(cfg, log=print):
    ok = True
    log("Python %s" % sys.version.split()[0])
    if sys.version_info < (3, 11):
        log("FAIL: Python 3.11+ required")
        ok = False
    for module in ("nacl", "qrcode"):
        try:
            __import__(module)
            log("OK: %s importable" % module)
        except Exception as e:
            log("FAIL: %s missing (%s); run install_deps" % (module, e))
            ok = False
    log("State dir: %s" % cfg["state_dir"])
    log("Adapter: %s" % cfg["adapter_type"])
    log("Configured reply scope: %s (server scope is authoritative; "
        "group @ needs owner_dm_and_group_mention on both sides)"
        % cfg["reply_scope"])
    return 0 if ok else 1


def cmd_pair(cfg, log=print):
    state = State(cfg["state_dir"])
    api = _api(cfg)
    bot = pairing.ensure_bot_account(api, state, cfg, log)
    pairing.register_bot(api)
    log("Bot registered (pending). Generating pairing QR code ...")
    pairing.wait_for_pairing(api, state, cfg, log)
    bot["refresh_token"] = api.refresh_token
    state.set_bot(bot)
    log("Pairing complete. Start the bridge with: run_bridge")
    return 0


def _adapter_ask(cfg, batch, log):
    if cfg["adapter_type"] == "command":
        return command_adapter.ask(cfg, batch, log=log)
    return file_adapter.ask(cfg, batch, log=log)


def _status_action(api, state, log):
    """('active'|'paused'|'stop', status_dict) for this round.

    Stop paths clear every cached group key first: a binding
    that is revoked, deleted or now owned by someone else must
    not leave group decryption material behind. Paused keeps
    the keys -- the binding still exists and will resume.
    """
    status = health.self_status(api)
    value = status.get("status")
    if value in STOP_STATUSES:
        state.clear_all_group_keys()
        log("Binding %s on the server; group keys cleared, stopping."
            % value)
        return "stop", status
    if status.get("owner_id") != state.owner_id:
        state.clear_all_group_keys()
        log("Owner mismatch (unbound or re-bound); group keys "
            "cleared, refusing to answer (fail-closed).")
        return "stop", status
    if value == "paused":
        return "paused", status
    if value != "active":
        state.clear_all_group_keys()
        log("Unexpected binding status %r; group keys cleared, "
            "stopping (fail-closed)." % value)
        return "stop", status
    return "active", status


def _process_dm(api, state, cfg, bot, bot_secret, owner_public,
                runtime, log) -> bool:
    """One DM poll. Returns True when rows were consumed."""
    rows = poller.fetch_new_messages(api, bot["bot_id"], state.cursor)
    batch, last_cursor, handled = poller.build_batch(
        rows, state.owner_id, bot_secret, owner_public,
        state.seen_ids("dm"), cfg["max_input_chars"])
    if batch is None:
        if last_cursor:
            state.set_cursor(*last_cursor)
            state.mark_seen(handled, namespace="dm")
        return bool(rows)
    state.write_pending(batch)
    cooldown = cfg["cooldown_seconds"] - (
        time.time() - runtime["last_dm_reply_at"])
    if cooldown > 0:
        time.sleep(cooldown)
    reply = _adapter_ask(cfg, batch, log)
    if reply.strip():
        result = sender.send_reply(
            api, state, bot["bot_id"], state.owner_id,
            bot_secret, owner_public, batch["batch_key"],
            reply.strip())
        log("Reply %s for batch %s" % (result, batch["batch_key"]))
        runtime["last_dm_reply_at"] = time.time()
    else:
        log("Adapter chose silence for batch %s" % batch["batch_key"])
    if last_cursor:
        state.set_cursor(*last_cursor)
    state.mark_seen(handled, namespace="dm")
    state.clear_pending()
    return True


def _recheck_group_send(api, state, cfg, bot_id, group_id, log):
    """Fresh binding/scope/membership/mute check before sending.

    Returns (ok, action): action is 'ok', 'skip' (drop this
    reply: removed, muted, or scope no longer covers groups),
    'paused' or 'stop' (binding-level; a pause must not commit
    the group cursor, a stop ends the bridge).
    """
    action, status = _status_action(api, state, log)
    if action != "active":
        return False, action
    if not groups.group_scope_allowed(status, cfg):
        log("Group scope not granted on the server; dropping "
            "group reply (fail-closed).")
        return False, "skip"
    member = groups.fetch_membership(api, bot_id, group_id)
    if member is None:
        state.clear_group(group_id)
        log("No longer a member of group %s; group key cleared, "
            "reply dropped." % group_id)
        return False, "skip"
    if groups.is_muted(member):
        log("Muted in group %s; reply skipped." % group_id)
        return False, "skip"
    return True, "ok"


def _process_groups(api, state, cfg, bot, bot_secret, status,
                    runtime, log):
    """One group round. Returns (action, worked).

    action is 'ok', 'paused' or 'stop'; worked says whether any
    group rows were consumed (so the caller need not sleep).
    """
    if not groups.group_scope_allowed(status, cfg):
        if not runtime.get("group_scope_announced"):
            runtime["group_scope_announced"] = True
            log("Group @ not enabled for this binding (server "
                "scope %r, config scope %r); DM only. Re-pair "
                "with the new scope to enable group replies."
                % (status.get("scope"), cfg["reply_scope"]))
        return "ok", False
    runtime["group_scope_announced"] = False
    bot_id = bot["bot_id"]
    worked = False
    synced = groups.sync_memberships(api, state, bot_id, log=log)
    current = synced["current"]
    if current:
        groups.sync_group_keys(api, state, bot_id, bot_secret,
                               group_ids=sorted(current), log=log)
    for group_id, member in current.items():
        if groups.is_muted(member):
            if group_id not in runtime["muted_announced"]:
                runtime["muted_announced"].add(group_id)
                log("Muted in group %s; not reading or replying "
                    "until the mute expires." % group_id)
            continue
        runtime["muted_announced"].discard(group_id)
        rows = poller.fetch_group_messages(
            api, group_id, state.group_cursor(group_id))
        if not rows:
            continue
        worked = True
        seen = state.seen_ids("group:%s" % group_id)
        built = poller.build_group_batches(
            rows, bot_id=bot_id, group_id=group_id,
            group_keys=state.group_keys_for(group_id), seen=seen,
            max_input_chars=cfg["max_input_chars"])
        if built["blocked_version"] is not None:
            # Missing key: sync immediately and rebuild the same
            # rows before deciding the cursor really must wait.
            groups.sync_group_keys(api, state, bot_id, bot_secret,
                                   group_ids=[group_id], log=log)
            built = poller.build_group_batches(
                rows, bot_id=bot_id, group_id=group_id,
                group_keys=state.group_keys_for(group_id), seen=seen,
                max_input_chars=cfg["max_input_chars"])
        if built["blocked_version"] is not None:
            backlog_limit = cfg["group_missing_key_backlog_limit"]
            if len(rows) >= backlog_limit:
                built = poller.build_group_batches(
                    rows, bot_id=bot_id, group_id=group_id,
                    group_keys=state.group_keys_for(group_id),
                    seen=seen,
                    max_input_chars=cfg["max_input_chars"],
                    skip_missing_key=True)
                log("Group %s: %d message(s) skipped after the "
                    "missing-key backlog cap (%d); the group key "
                    "for that version never arrived."
                    % (group_id, built["skipped_missing"],
                       backlog_limit))
            else:
                note = (group_id, built["blocked_version"])
                if note not in runtime["missing_key_announced"]:
                    runtime["missing_key_announced"].add(note)
                    log("Group %s: waiting for group key v%d; "
                        "cursor held so the @ is not lost." % note)
        completed_ids = []
        for batch in built["batches"]:
            state.write_pending(batch)
            reply = _adapter_ask(cfg, batch, log)
            if not reply.strip():
                log("Adapter chose silence for batch %s"
                    % batch["batch_key"])
                state.clear_pending()
                completed_ids.extend(
                    m["id"] for m in batch["messages"])
                continue
            ok, action = _recheck_group_send(
                api, state, cfg, bot_id, group_id, log)
            if not ok:
                state.clear_pending()
                if action in ("paused", "stop"):
                    # Cursor stays put so this batch is retried,
                    # but batches already answered this round are
                    # marked seen so they are not re-asked.
                    if completed_ids:
                        state.mark_seen(
                            completed_ids,
                            namespace="group:%s" % group_id)
                    return action, worked
                completed_ids.extend(
                    m["id"] for m in batch["messages"])
                continue
            latest = state.latest_group_key(group_id)
            if latest is None:
                log("Group %s: no cached group key to reply with; "
                    "reply dropped." % group_id)
                state.clear_pending()
                completed_ids.extend(
                    m["id"] for m in batch["messages"])
                continue
            # Per-group rate limit against @ chains.
            wait = cfg["group_cooldown_seconds"] - (
                time.time()
                - runtime["last_group_reply_at"].get(group_id, 0.0))
            if wait > 0:
                time.sleep(wait)
            key_version, group_key = latest
            result = sender.send_group_reply(
                api, state, bot_id, group_id, batch["sender_id"],
                group_key, key_version, batch["batch_key"],
                reply.strip())
            log("Group reply %s for batch %s"
                % (result, batch["batch_key"]))
            runtime["last_group_reply_at"][group_id] = time.time()
            state.clear_pending()
            completed_ids.extend(m["id"] for m in batch["messages"])
        if built["last_cursor"]:
            state.set_group_cursor(group_id, *built["last_cursor"])
        if built["handled_ids"]:
            state.mark_seen(built["handled_ids"],
                            namespace="group:%s" % group_id)
    return "ok", worked


def cmd_run(cfg, log=print, max_rounds=None):
    state = State(cfg["state_dir"])
    bot = state.bot
    if not bot.get("username") or not state.owner_id:
        log("Not paired yet. Run pair first.")
        return 2
    api = _api(cfg)
    pairing.ensure_bot_account(api, state, cfg, log)
    bot = state.bot
    bot_secret = crypto.unb64(bot["secret_key_b64"])
    profile = poller.owner_profile(api, state.owner_id)
    if not profile or not profile.get("public_key"):
        log("Owner profile/public key not found; refusing to run "
            "(fail-closed).")
        return 2
    owner_public = crypto.unb64(profile["public_key"])
    log("Bridge running. Owner DM%s answered. Ctrl-C to stop."
        % (" and group @ (when the server scope grants it)"
           if cfg["reply_scope"] == SCOPE_DM_AND_GROUP else " only"))
    runtime = {"last_dm_reply_at": 0.0, "last_group_reply_at": {},
               "muted_announced": set(),
               "missing_key_announced": set(),
               "group_scope_announced": False}
    last_heartbeat = 0.0
    rounds = 0
    while max_rounds is None or rounds < max_rounds:
        rounds += 1
        try:
            action, status = _status_action(api, state, log)
            if action == "stop":
                return 3
            if action == "paused":
                # Stop reading and replying; keep group keys.
                time.sleep(cfg["poll_interval_seconds"])
                continue
            if time.time() - last_heartbeat > 60:
                health.heartbeat(api)
                last_heartbeat = time.time()
            worked = _process_dm(api, state, cfg, bot, bot_secret,
                                 owner_public, runtime, log)
            group_action, group_worked = _process_groups(
                api, state, cfg, bot, bot_secret, status, runtime,
                log)
            worked = worked or group_worked
            if group_action == "stop":
                return 3
            if group_action == "paused":
                time.sleep(cfg["poll_interval_seconds"])
                continue
            if not worked:
                time.sleep(cfg["poll_interval_seconds"])
        except ServerNotReady:
            log("Server not ready: schema-v31/v32 has not been run "
                "yet. Stopping honestly.")
            return 4
        except RuntimeError as e:
            if str(e).startswith("Server not ready"):
                log("%s Stopping honestly." % e)
                return 4
            raise
        except ApiError as e:
            if e.status == 401 and api.refresh():
                bot["refresh_token"] = api.refresh_token
                state.set_bot(bot)
                continue
            log("API error (will retry): %s" % e)
            time.sleep(cfg["poll_interval_seconds"])
        except KeyboardInterrupt:
            log("Stopped.")
            return 0
    return 0


def cmd_status(cfg, log=print):
    state = State(cfg["state_dir"])
    bot = state.bot
    log("Bot account: %s" % (bot.get("username") or "(not created)"))
    log("Bound owner: %s" % (state.owner_id or "(not paired)"))
    log("Configured reply scope: %s" % cfg["reply_scope"])
    log("DM cursor: %s" % (state.cursor,))
    log("Groups in snapshot: %d (cached group keys: %d group(s))"
        % (len(state.groups), len(state.group_keys)))
    log("Pending batch: %s" % bool(state.read_pending()))
    if bot.get("username"):
        api = _api(cfg)
        try:
            pairing.ensure_bot_account(api, state, cfg, log)
            log("Server status: %s" % health.self_status(api))
        except Exception as e:
            log("Server status check failed: %s" % e)
    return 0


def cmd_doctor(cfg, log=print):
    rc = cmd_check_env(cfg, log)
    state = State(cfg["state_dir"])
    log("State readable: bot=%s owner=%s groups=%d"
        % (bool(state.bot), bool(state.owner_id), len(state.groups)))
    for path in (cfg["state_dir"], cfg["inbox_dir"], cfg["outbox_dir"]):
        log("Dir %s exists=%s" % (path, os.path.isdir(path)))
    api = _api(cfg)
    try:
        api.rpc("txbot_heartbeat", {})
        log("Server TXBot RPC reachable (heartbeat answered).")
    except ServerNotReady:
        log("Server not ready: schema-v31/v32 has not been run yet. "
            "Pairing cannot complete until the server owner runs "
            "schema-v31 then schema-v32.")
    except ApiError as e:
        log("Server probe: %s (expected before pairing: not_owner "
            "means the RPC exists)" % e.message[:120])
    return rc


def main(argv=None):
    parser = argparse.ArgumentParser(prog="txbot-bridge")
    parser.add_argument("command",
                        choices=["check-env", "pair", "run", "status",
                                 "doctor"])
    parser.add_argument("--config", default="config.toml")
    args = parser.parse_args(argv)
    cfg = load_config(args.config if os.path.exists(args.config) else None)
    fn = {"check-env": cmd_check_env, "pair": cmd_pair,
          "run": cmd_run, "status": cmd_status,
          "doctor": cmd_doctor}[args.command]
    try:
        return fn(cfg)
    except RuntimeError as e:
        print("ERROR: %s" % e, file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
