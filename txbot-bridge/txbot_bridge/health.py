"""Heartbeat + self status (pause/unbind must stop replies)."""
from .api import ApiError, ServerNotReady


def self_status(api) -> dict:
    """Server-side truth for this bot: status/owner_id/scope.

    status is one of pending/active/paused/disabled/deleted, or
    'unregistered' when the bot never registered.
    """
    try:
        result = api.rpc("txbot_self_status", {})
    except ServerNotReady:
        raise RuntimeError(
            "Server not ready: schema-v31 has not been run yet.")
    if isinstance(result, list):
        result = result[0] if result else {}
    return result or {}


def heartbeat(api) -> bool:
    try:
        api.rpc("txbot_heartbeat", {})
        return True
    except ServerNotReady:
        raise RuntimeError(
            "Server not ready: schema-v31 has not been run yet.")
    except ApiError:
        return False
