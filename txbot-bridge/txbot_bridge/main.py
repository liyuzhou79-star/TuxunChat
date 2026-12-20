"""TXBot bridge CLI: check-env / pair / run / status / doctor."""
import argparse
import os
import sys
import time

from . import crypto, health, pairing, poller, sender
from .adapters import command as command_adapter
from .adapters import file_inbox as file_adapter
from .api import ApiError, ServerNotReady, Supabase
from .config import load_config
from .state import State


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
    log("Scope: owner_dm_only (group replies not open in this version)")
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
    log("Bridge running. Only the bound owner DM is answered. "
        "Ctrl-C to stop.")
    last_heartbeat = 0.0
    last_reply_at = 0.0
    rounds = 0
    while max_rounds is None or rounds < max_rounds:
        rounds += 1
        try:
            if time.time() - last_heartbeat > 60:
                status = health.self_status(api)
                last_heartbeat = time.time()
                if status.get("status") in ("revoked", "deleted",
                                            "disabled"):
                    log("Binding %s on the server; stopping."
                        % status.get("status"))
                    return 3
                if status.get("status") == "paused":
                    time.sleep(cfg["poll_interval_seconds"])
                    continue
                if status.get("owner_id") != state.owner_id:
                    log("Owner mismatch; refusing to answer "
                        "(fail-closed).")
                    return 3
            rows = poller.fetch_new_messages(
                api, bot["bot_id"], state.cursor)
            batch, last_cursor, handled = poller.build_batch(
                rows, state.owner_id, bot_secret, owner_public,
                state.seen_ids(), cfg["max_input_chars"])
            if batch is None:
                if last_cursor:
                    state.set_cursor(*last_cursor)
                    state.mark_seen(handled)
                time.sleep(cfg["poll_interval_seconds"])
                continue
            state.write_pending(batch)
            cooldown = cfg["cooldown_seconds"] - (time.time() - last_reply_at)
            if cooldown > 0:
                time.sleep(cooldown)
            reply = _adapter_ask(cfg, batch, log)
            if reply.strip():
                result = sender.send_reply(
                    api, state, bot["bot_id"], state.owner_id,
                    bot_secret, owner_public, batch["batch_key"],
                    reply.strip())
                log("Reply %s for batch %s" % (result, batch["batch_key"]))
                last_reply_at = time.time()
            else:
                log("Adapter chose silence for batch %s"
                    % batch["batch_key"])
            if last_cursor:
                state.set_cursor(*last_cursor)
            state.mark_seen(handled)
            state.clear_pending()
        except ServerNotReady:
            log("Server not ready: schema-v31 has not been run yet. "
                "Stopping honestly.")
            return 4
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
    log("Cursor: %s" % (state.cursor,))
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
    log("State readable: bot=%s owner=%s"
        % (bool(state.bot), bool(state.owner_id)))
    for path in (cfg["state_dir"], cfg["inbox_dir"], cfg["outbox_dir"]):
        log("Dir %s exists=%s" % (path, os.path.isdir(path)))
    api = _api(cfg)
    try:
        api.rpc("txbot_heartbeat", {})
        log("Server TXBot RPC reachable (heartbeat answered).")
    except ServerNotReady:
        log("Server not ready: schema-v31 has not been run yet. "
            "Pairing cannot complete until the server owner runs it.")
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
