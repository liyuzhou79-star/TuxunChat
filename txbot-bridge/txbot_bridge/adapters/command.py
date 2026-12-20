"""Command adapter: run a user-configured command per batch.

The batch JSON goes to stdin; the command prints
{"reply": "..."} (or plain text) on stdout.
"""
import json
import shlex
import subprocess


def ask(cfg, batch: dict, timeout_seconds=600, log=print):
    command = cfg.get("adapter_command") or ""
    if not command:
        raise RuntimeError(
            "adapter type is command but adapter.command is empty "
            "in config.toml")
    proc = subprocess.run(
        shlex.split(command),
        input=json.dumps(batch, ensure_ascii=False).encode("utf-8"),
        stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        timeout=timeout_seconds)
    if proc.returncode != 0:
        raise RuntimeError(
            "adapter command failed (%d): %s"
            % (proc.returncode,
               proc.stderr.decode("utf-8", "replace")[:300]))
    out = proc.stdout.decode("utf-8", "replace").strip()
    try:
        return str(json.loads(out).get("reply", ""))
    except Exception:
        return out
