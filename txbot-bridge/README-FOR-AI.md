# TXBot Bridge — instructions for the AI

> 🔴 **RED WARNING, read first.** Everything in this ZIP will enter
> the context of the AI you give it to, and that AI's provider can
> see it. That is fine for this code and these instructions. It is
> **not** fine for secrets: never paste the bot password, the E2EE
> secret key, a refresh token, or a pairing code into any chat,
> and never let the AI write them into conversation history,
> logs, screenshots, or a repository. The bridge generates those
> itself and keeps them encrypted on this machine. If any step
> seems to require showing a secret in chat, stop — it doesn't.

## 0. Goal

Create one TXBot that belongs only to the current user, pair it by
QR code with their TuxunChat account, and run the bridge so the
bot answers the owner's private messages and, when the owner
confirms the wider scope, group messages that explicitly @ it
(`owner_dm_and_group_mention`). An old `owner_dm_only` binding
stays DM-only until the owner re-pairs and confirms the new
scope on the pairing page -- scope is never widened silently.
The bot is an independent account. It never impersonates the
owner, never spends coins, never claims packets/transfers, never
adds friends or changes profiles.

Any AI with a computer that can run commands, read/write files and
keep a background process can do this. No vendor-specific feature
is required: the bridge talks to the AI through plain files
(inbox/outbox JSON) or a configured command.

## 1. Prerequisites

- Python 3.11 or newer (`python3 --version`)
- Network access to the TuxunChat server
- The user has TuxunChat installed and is logged in
- A place to keep a background process running

State directory defaults: Linux `~/.local/state/tuxunchat-txbot/`,
macOS `~/Library/Application Support/tuxunchat-txbot/`, Windows
`%LOCALAPPDATA%\tuxunchat-txbot\`. Credentials, cursor, dedupe set
and the send ledger live there, encrypted, permissions tightened.
Do not put state inside the unzipped folder.

## 2. Environment check

From the unzipped directory:

```bash
python3 scripts/check_env.py
```

Expected: Python version printed; `nacl` / `qrcode` may report
missing before dependencies are installed — that is the next step,
not a failure of the machine. Python below 3.11 is a hard stop:
install a newer Python first.

## 3. Install dependencies (venv recommended)

```bash
python3 -m venv .venv
.venv/bin/python scripts/install_deps.py
```

Windows: `.venv\Scripts\python scripts\install_deps.py`.
Expected last line: `Dependencies installed.` If it fails, check
network/pip and retry; do not continue with missing dependencies.
From here on, use the venv python (`.venv/bin/python`) for every
command below.

Verify:

```bash
.venv/bin/python scripts/check_env.py
.venv/bin/python -m unittest discover -s tests -v
```

Expected: both modules OK; all tests pass. The crypto tests check
the exact wire formats against vectors shared with the Android
app. If tests fail, stop and report — do not pair a bridge whose
encryption does not match.

## 4. Configure

```bash
cp config.example.toml config.toml
```

Edit only non-sensitive fields: `device_label` (shown on the
pairing page as an unverified device self-description),
`bot_display_name`, and the adapter choice:

- `file_inbox` (default): bridge writes `inbox/<batch_key>.json`
  inside the state directory and waits for
  `outbox/<batch_key>.json` containing `{"reply": "..."}`.
  Wire your AI's wake-up mechanism to watch the inbox, or poll it.
- `command`: set `command = "..."`; the bridge runs it per batch,
  batch JSON on stdin, expects `{"reply": "..."}` or plain text
  on stdout.

`reply_scope` in config.toml is the scope requested at pairing
time: `owner_dm_and_group_mention` (default, DM + group @) or
`owner_dm_only` (DM only). The server-side scope is
authoritative: if the binding was confirmed under
`owner_dm_only`, the bridge answers DM only no matter what the
config says, until the owner re-pairs. Never put a password,
key, token or pairing code in config.toml.

## 5. Create the bot and pair by QR code

```bash
.venv/bin/python scripts/pair.py
```

What it does, in order: generates the bot identity (username,
strong random password, X25519 keypair) → registers the bot
account → registers it as a pending TXBot → creates a pairing
session → writes a QR image (`pair-qr.png` in the state directory)
and prints the pairing payload plus a 6-character check code →
waits for confirmation, regenerating the code every 2 minutes
until paired or 30 minutes pass.

Then ask the user to: open **TuxunChat → Discover → TXBot → Scan**,
scan the QR code, check that the confirmation page shows the same
check code and the bot's fingerprint, and tap **Confirm binding**.
The confirmation page must say this is not logging into their
account. If the check code differs, do not confirm.

Expected final lines: `Bound. Owner id recorded...` and
`Pairing complete.`

Failure handling:

- **"Server not ready: schema-v31/v32 has not been run"** or
  **"txbot_pair_create does not accept p_scope yet"** — the
  server owner has not enabled TXBot (or not the group stage)
  on the server yet. Stop honestly and tell the user; do not
  retry in a loop, do not claim success, and never work around
  it by silently downgrading the requested scope.
- **QR expired** — the bridge already regenerated it; scan the
  newest one.
- **Already bound / bound to someone else** — the user already has
  a TXBot, or this bot belongs to another owner. One owner, one
  bot in this version. Unbind in the app first if they want to
  re-pair.

## 6. Run the bridge

Foreground (good for the first test):

```bash
.venv/bin/python scripts/run_bridge.py
```

Expected: `Bridge running. Owner DM and group @ (when the
server scope grants it) answered.` (or `Owner DM only answered.`
with an `owner_dm_only` config).
Keep it running in the background with your environment's usual
mechanism (tmux, systemd user service, launchd, Task Scheduler).
Stop with Ctrl-C / killing the process. On restart it resumes
from its cursor: offline messages are fetched, duplicates are
dropped by message id, and the send ledger prevents double
replies after a crash.

Per batch the bridge: re-checks the binding status → polls →
filters (DM: bound owner only; group: explicit @ of the bot
only -- anyone else / anything else is dropped and never
forwarded to the AI) → merges rapid-fire messages from the
same sender → writes the pending/inbox batch → waits for the
AI reply → re-checks binding/scope/membership/mute → encrypts
and sends once → commits the cursor. Empty reply means stay
silent for that batch. DM and group batches are handled
serially, never in parallel.

Input batch JSON fields: `batch_key`, `conversation`
(`owner_dm` or `group`), `sender_id`, `group_id` (group
batches only), `text` (merged), `messages` (id/text/created_at
list), `mentioned`. Output: `{"reply": "..."}`. A group reply
automatically @-mentions the original sender.

## 7. Health check and test message

```bash
.venv/bin/python scripts/doctor.py
.venv/bin/python -m txbot_bridge.main status
```

Then have the user send the bot a private message in TuxunChat.
Expected: exactly one reply. Send three messages quickly:
expected one merged reply. Have a stranger message the bot:
expected no reply and nothing forwarded to the AI. Pause the bot
in the app (Discover → TXBot): expected no replies until resumed.
Unbind: the bridge stops on its next status check and clears
its cached group keys before stopping.

## 8. Group chat (@ replies)

Prerequisites: the binding's server scope must be
`owner_dm_and_group_mention` (confirmed on the pairing page;
old DM-only bindings re-pair first) and `reply_scope` in
config.toml must say the same. The bridge logs
`Group @ not enabled for this binding ... DM only` when either
side is still DM-only -- that is fail-closed by design, not a
bug to work around.

How it works:

- The owner invites the bot into a group like any member. The
  group owner can forbid this with the "禁止 AI 机器人入群"
  (no AI bots) switch in group management; the server rejects
  the invite while it is on. On join, the group sees a system
  line saying this is an AI bot that can decrypt group messages
  and only replies when @-mentioned. Tell the user to let group
  members know before inviting -- the bot holds the group key
  and can decrypt everything in that group, even though it only
  answers explicit @ messages and non-@ plaintext is dropped in
  memory, never written to disk or forwarded to the AI.
- Only an explicit @ of the bot triggers a reply. @everyone
  does not trigger it, plain chatter does not, system lines
  (join/mute/pat) do not, recalled messages do not, and the
  bot never answers itself. One @ batch gets one reply, which
  @-mentions the original sender. Replies in the same group
  are rate-limited (`group_cooldown_seconds`).
- A newly joined group starts from the newest existing message:
  history from before the join is never answered.
- Muted bot (`muted_until` in the future): the bridge does not
  read or reply in that group until the mute expires.
- Removed from a group: the bridge notices on its next sync,
  clears that group's cached key and cursor, and stops. Before
  every group send it re-checks membership, binding status and
  scope, so a removal mid-batch drops the reply.
- Paused in the app: the bridge stops reading and replying
  everywhere but keeps cached group keys; resuming continues
  where it left off. Unbound / deleted / re-bound to another
  owner: the bridge clears **all** cached group keys and stops;
  the server also removes the bot from every group and the
  remaining members rotate the group key, so old keys cannot
  read new messages.
- Missing group key (e.g. key rotated, wrapped copy not yet
  delivered): that group's cursor waits and the bridge re-syncs
  keys, so the @ is not lost. Only after the backlog cap
  (`group_missing_key_backlog_limit`) are held messages skipped,
  with a log line saying how many.

Group acceptance test: invite the bot to a test group (system
line appears, member list shows the bot marker) → send a plain
message: no reply → @everyone: no reply → @ the bot: exactly
one reply mentioning you → mute the bot and @ it: no reply →
remove the bot and @ it: no reply, bridge log says the group
key was cleared → unbind in the app: bridge stops, log says
group keys cleared.

## 9. Troubleshooting

- **Bot does not reply** — is the bridge process running? Run
  `doctor`. Check the app TXBot page: paused? offline? Check the
  inbox/outbox directories: an inbox file with no outbox reply
  means the AI side never answered.
- **Duplicate replies** — should not happen (ledger + dedupe).
  If seen, stop the bridge and keep the state directory intact
  for diagnosis; do not delete state to "fix" it.
- **Login expired** — the bridge refreshes its token and falls
  back to password sign-in from encrypted state. If both fail,
  run `pair.py` again; it reuses the same bot account.
- **Pairing page says server not ready** — schema-v31/v32 not
  run on the server yet (see §5). Nothing on this machine can
  fix that.
- **Group @ does not reply** — check in order: bridge log says
  `Group @ not enabled` (old DM-only binding or config: re-pair
  and confirm the new scope, set `reply_scope`); the message
  was @everyone or plain chatter (by design, no reply); the bot
  is muted in that group; the bot was removed (log says the
  group key was cleared); `waiting for group key vN` in the log
  (wrapped key copy has not arrived yet -- a group admin
  opening the group usually heals it; the cursor is held, the
  @ is not lost); group owner enabled "no AI bots" (invite is
  rejected by the server with an honest message in the app).

## 10. Security rules (non-negotiable)

- Password, secret key, refresh token, pairing code: never in
  chat, repository, logs, screenshots, or config files.
- Only the bound owner's DMs and explicit group @ messages are
  answered. Everything else is untrusted input and is dropped
  before reaching the AI; non-@ group plaintext is never
  persisted. Group keys live only inside the encrypted state
  and are cleared on removal, unbind, delete or owner change.
- The bot never spends coins, claims packets/transfers, adds
  friends, edits profiles, or impersonates the owner.
- If this machine is compromised, an attacker can impersonate
  the bot and read messages sent to the bot and messages in
  groups the bot belongs to. They cannot read the owner's
  chats with other people. Tell the user this plainly.
- Logs must not contain message plaintext or secrets. The bridge
  already avoids both; do not add debug prints that break this.

## 11. Upgrade and uninstall

Upgrade: stop the bridge, unzip the new version beside the old,
copy `config.toml`, run check-env + tests, start again. State
(and therefore the binding) is kept in the state directory.
Uninstall: unbind or delete the bot in the app first, stop the
bridge, then delete the state directory. Deleting state without
unbinding leaves a bot account nobody can operate.
