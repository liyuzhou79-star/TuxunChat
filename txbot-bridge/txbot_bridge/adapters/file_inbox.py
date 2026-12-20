"""File inbox adapter (works with any AI that can read/write files).

Bridge writes inbox/<batch_key>.json, then waits for
outbox/<batch_key>.json containing {"reply": "..."}.
Input JSON: batch_key, conversation (owner_dm or group),
sender_id, group_id (group batches only), text, messages,
mentioned. Group batches only ever contain explicit @
messages; non-@ group plaintext never reaches the inbox. Output JSON: {"reply": "text"} (empty reply = stay
silent for this batch).
"""
import json
import os
import time


def ask(cfg, batch: dict, timeout_seconds=600, log=print):
    inbox, outbox = cfg["inbox_dir"], cfg["outbox_dir"]
    os.makedirs(inbox, exist_ok=True)
    os.makedirs(outbox, exist_ok=True)
    name = batch["batch_key"] + ".json"
    in_path = os.path.join(inbox, name)
    out_path = os.path.join(outbox, name)
    if os.path.exists(out_path):
        os.remove(out_path)
    tmp = in_path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(batch, fh, ensure_ascii=False)
    os.replace(tmp, in_path)
    log("Wrote inbox file %s; waiting for outbox reply ..." % in_path)
    deadline = time.time() + timeout_seconds
    while time.time() < deadline:
        if os.path.exists(out_path):
            with open(out_path, "r", encoding="utf-8") as fh:
                reply = json.load(fh).get("reply", "")
            os.remove(out_path)
            try:
                os.remove(in_path)
            except OSError:
                pass
            return str(reply)
        time.sleep(1)
    raise TimeoutError(
        "no outbox reply within %ds; batch kept in pending" % timeout_seconds)
