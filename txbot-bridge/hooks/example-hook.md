# Example wake-up wiring (adapt to your AI)

1. Run the bridge with the default `file_inbox` adapter.
2. Watch `<state_dir>/inbox/` for new `*.json` files.
3. On a new file, wake your AI with the file path. The file
   contains `batch_key`, `text` (merged owner messages),
   `messages`, `conversation` and `sender_id`.
4. The AI writes `<state_dir>/outbox/<batch_key>.json`:
   `{"reply": "your answer"}`. An empty reply means stay silent.
5. The bridge encrypts, sends once (ledger-guarded), and
   commits its cursor.

Never put the bot password, secret key, refresh token or a
pairing code into the wake-up prompt or chat history.
