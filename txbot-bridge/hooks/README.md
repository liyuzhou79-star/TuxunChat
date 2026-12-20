# Hook-style integration (optional)

The bridge does not assume any vendor's hook system. Two
portable interfaces are built in:

- **File inbox** (default): the bridge writes
  `inbox/<batch_key>.json` and waits for
  `outbox/<batch_key>.json` with `{"reply": "..."}`.
- **Command**: the bridge runs your configured command per
  batch, batch JSON on stdin, `{"reply": "..."}` or plain text
  on stdout.

If your AI environment supports wake-up hooks, wire the hook to
watch the inbox directory: when a new inbox file appears, wake
the AI, let it read the batch, and write the outbox reply. The
bridge handles encryption, dedupe and sending; the AI only ever
sees decrypted owner text and returns reply text.
