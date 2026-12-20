"""Group @ tests (design card section 172.4)."""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from txbot_bridge import crypto, groups, main, pairing, poller, sender
from txbot_bridge.api import ServerNotReady
from txbot_bridge.config import load_config
from txbot_bridge.state import State

BOT = "bot-1"
GROUP = "group-1"
KEY = bytes(range(32))


def row(mid, sender_id, plain, version=1, key=KEY, **extra):
    base = {"id": mid, "group_id": GROUP, "sender_id": sender_id,
            "msg_type": "text", "created_at": "2026-12-21T00:00:%sZ"
            % mid[-2:], "recalled_at": None,
            "ciphertext": crypto.encrypt_group_text(
                plain, key, version)}
    base.update(extra)
    return base


def build(rows, keys=None, seen=None, **kw):
    return poller.build_group_batches(
        rows, bot_id=BOT, group_id=GROUP,
        group_keys={1: KEY} if keys is None else keys,
        seen=seen or set(), **kw)


class GroupFilterTest(unittest.TestCase):
    def test_mention_triggers_batch_fields(self):
        built = build([row("m01", "alice",
                           crypto.encode_envelope("hi bot", [BOT]))])
        self.assertEqual(1, len(built["batches"]))
        batch = built["batches"][0]
        self.assertEqual("group", batch["conversation"])
        self.assertEqual(GROUP, batch["group_id"])
        self.assertEqual("alice", batch["sender_id"])
        self.assertEqual("hi bot", batch["text"])
        self.assertTrue(batch["mentioned"])
        self.assertRegex(batch["batch_key"], r"^[A-Za-z0-9._-]+$")
        self.assertIn(GROUP, batch["batch_key"])

    def test_no_mention_and_mention_all_do_not_trigger(self):
        built = build([
            row("m01", "alice", "plain group chatter"),
            row("m02", "alice", crypto.encode_envelope(
                "everyone look", [], mention_all=True)),
            row("m03", "alice", crypto.encode_envelope(
                "hi someone else", ["carol"], mention_all=True)),
        ])
        self.assertEqual([], built["batches"])
        self.assertEqual(["m01", "m02", "m03"], built["handled_ids"])

    def test_own_recalled_kind_and_nontext_skipped(self):
        built = build([
            row("m01", BOT, crypto.encode_envelope("self", [BOT])),
            row("m02", "alice", crypto.encode_envelope("gone", [BOT]),
                recalled_at="2026-12-21T00:01:00Z"),
            row("m03", "alice", crypto.encode_envelope(
                "joined", [BOT], kind="botjoin")),
            row("m04", "alice", crypto.encode_envelope("pic", [BOT]),
                msg_type="image"),
        ])
        self.assertEqual([], built["batches"])
        self.assertEqual(4, len(built["handled_ids"]))

    def test_batches_split_per_sender_and_merge_same_sender(self):
        built = build([
            row("m01", "alice", crypto.encode_envelope("a1", [BOT])),
            row("m02", "bob", crypto.encode_envelope("b1", [BOT])),
            row("m03", "alice", crypto.encode_envelope("a2", [BOT])),
        ])
        self.assertEqual(2, len(built["batches"]))
        by_sender = {b["sender_id"]: b for b in built["batches"]}
        self.assertEqual("a1\na2", by_sender["alice"]["text"])
        self.assertEqual("b1", by_sender["bob"]["text"])
        self.assertNotEqual(by_sender["alice"]["batch_key"],
                            by_sender["bob"]["batch_key"])

    def test_missing_key_blocks_cursor_until_cap(self):
        rows = [
            row("m01", "alice", crypto.encode_envelope("ok", [BOT])),
            row("m02", "alice", crypto.encode_envelope("new", [BOT]),
                version=2),
            row("m03", "alice", crypto.encode_envelope("later", [BOT])),
        ]
        built = build(rows)
        self.assertEqual(2, built["blocked_version"])
        self.assertEqual(["m01"], built["handled_ids"])
        self.assertEqual(rows[0]["created_at"],
                         built["last_cursor"][0])
        self.assertEqual("m01", built["last_cursor"][1])
        # Backlog cap reached: skip the missing-key row, keep going.
        built = build(rows, skip_missing_key=True)
        self.assertIsNone(built["blocked_version"])
        self.assertEqual(1, built["skipped_missing"])
        self.assertEqual(["m01", "m02", "m03"], built["handled_ids"])

    def test_env2_decode_keeps_m_ma_kind(self):
        env = crypto.decode_envelope_full(crypto.encode_envelope(
            "x", [BOT], mention_all=True, kind="botjoin"))
        self.assertEqual([BOT], env["mentions"])
        self.assertTrue(env["mention_all"])
        self.assertEqual("botjoin", env["kind"])
        self.assertEqual(3, crypto.parse_group_version("gv1:3:a:b"))
        self.assertIsNone(crypto.parse_group_version("v1:a:b"))
        self.assertIsNone(crypto.parse_group_version("gv1:0:a:b"))


class FakeGroupApi:
    def __init__(self):
        self.memberships = []
        self.key_rows = []
        self.profiles = []
        self.latest = []

    def select(self, table, query):
        if table == "group_members":
            return list(self.memberships)
        if table == "group_keys":
            return list(self.key_rows)
        if table == "profiles":
            return list(self.profiles)
        if table == "group_messages":
            return list(self.latest)
        return []


class GroupSyncTest(unittest.TestCase):
    def test_join_inits_cursor_and_removal_clears_key(self):
        api = FakeGroupApi()
        api.memberships = [{"group_id": GROUP, "user_id": BOT,
                            "role": "member", "joined_at": "t0",
                            "muted_until": None}]
        api.latest = [{"id": "m99",
                       "created_at": "2026-12-21T00:00:00Z"}]
        with tempfile.TemporaryDirectory() as tmp:
            state = State(tmp)
            result = groups.sync_memberships(api, state, BOT,
                                             log=lambda *a: None)
            self.assertEqual([GROUP], result["joined"])
            self.assertEqual(("2026-12-21T00:00:00Z", "m99"),
                             state.group_cursor(GROUP))
            state.set_group_key(GROUP, 1, KEY)
            api.memberships = []
            result = groups.sync_memberships(api, state, BOT,
                                             log=lambda *a: None)
            self.assertEqual([GROUP], result["left"])
            self.assertIsNone(state.group_key(GROUP, 1))
            self.assertIsNone(state.group_cursor(GROUP))
            self.assertEqual({}, state.groups)

    def test_key_sync_unwraps_gw1_into_encrypted_state(self):
        bot_pk, bot_sk = crypto.generate_keypair()
        wrapper_pk, wrapper_sk = crypto.generate_keypair()
        api = FakeGroupApi()
        api.key_rows = [{
            "group_id": GROUP, "user_id": BOT, "key_version": 1,
            "wrapped_by": "alice",
            "wrapped_key": crypto.wrap_group_key(KEY, wrapper_sk,
                                                bot_pk)}]
        api.profiles = [{"id": "alice",
                         "public_key": crypto.b64(wrapper_pk)}]
        with tempfile.TemporaryDirectory() as tmp:
            state = State(tmp)
            synced = groups.sync_group_keys(api, state, BOT, bot_sk,
                                            log=lambda *a: None)
            self.assertEqual(1, synced)
            self.assertEqual(KEY, State(tmp).group_key(GROUP, 1))
            with open(os.path.join(tmp, "state.enc"), "rb") as fh:
                self.assertNotIn(KEY, fh.read())

    def test_clear_all_and_old_state_compat_and_namespaces(self):
        with tempfile.TemporaryDirectory() as tmp:
            state = State(tmp)
            state.set_group_key(GROUP, 1, KEY)
            state.set_group_cursor(GROUP, "t", "m1")
            state.set_groups({GROUP: {"role": "member"}})
            state.mark_seen(["same-id"], namespace="dm")
            state.mark_seen(["same-id"], namespace="group:%s" % GROUP)
            state.ledger_put("k", {"status": "sent"}, namespace="dm")
            self.assertIsNone(state.ledger_get(
                "k", namespace="group:%s" % GROUP))
            state.clear_all_group_keys()
            again = State(tmp)
            self.assertEqual({}, again.group_keys)
            self.assertEqual({}, again.group_cursors)
            self.assertEqual({}, again.groups)
            self.assertIn("same-id", again.seen_ids("dm"))
            self.assertIn("same-id",
                          again.seen_ids("group:%s" % GROUP))
            # Pre-group state file: no group keys at all.
            for key in ("group_keys", "group_cursors", "groups"):
                again.data.pop(key, None)
            again.save()
            legacy = State(tmp)
            self.assertEqual({}, legacy.group_keys)
            self.assertEqual({}, legacy.groups)
            self.assertIsNone(legacy.group_cursor(GROUP))


class GroupSenderTest(unittest.TestCase):
    def test_group_ledger_prewrite_readback_no_duplicate(self):
        class FakeApi:
            def __init__(self):
                self.rows = []
                self.inserts = 0

            def insert(self, table, row, representation=False):
                assert table == "group_messages", table
                self.inserts += 1
                self.rows.append(row)

            def select(self, table, query):
                return [r for r in self.rows
                        if r["id"] in query]

        with tempfile.TemporaryDirectory() as tmp:
            state = State(tmp)
            api = FakeApi()
            first = sender.send_group_reply(
                api, state, BOT, GROUP, "alice", KEY, 1,
                "group-batch-1", "hello alice")
            second = sender.send_group_reply(
                api, state, BOT, GROUP, "alice", KEY, 1,
                "group-batch-1", "hello alice")
            self.assertEqual("sent", first)
            self.assertEqual("already-sent", second)
            self.assertEqual(1, api.inserts)
            sent = api.rows[0]
            self.assertEqual(GROUP, sent["group_id"])
            self.assertEqual(BOT, sent["sender_id"])
            plain = crypto.decrypt_group_text(sent["ciphertext"], KEY)
            env = crypto.decode_envelope_full(plain)
            self.assertEqual("hello alice", env["body"])
            self.assertEqual(["alice"], env["mentions"])
            entry = state.ledger_get(
                "group-batch-1", namespace="group:%s" % GROUP)
            self.assertEqual(sent["id"], entry["client_message_id"])
            self.assertEqual(1, entry["key_version"])
            self.assertEqual("sent", entry["status"])


class ScopeAndStatusTest(unittest.TestCase):
    def test_scope_fail_closed(self):
        cfg = {"reply_scope": "owner_dm_and_group_mention"}
        self.assertTrue(groups.group_scope_allowed(
            {"status": "active",
             "scope": "owner_dm_and_group_mention"}, cfg))
        self.assertFalse(groups.group_scope_allowed(
            {"status": "active", "scope": "owner_dm_only"}, cfg))
        self.assertFalse(groups.group_scope_allowed(
            {"status": "paused",
             "scope": "owner_dm_and_group_mention"}, cfg))
        self.assertFalse(groups.group_scope_allowed(
            {"status": "active",
             "scope": "owner_dm_and_group_mention"},
            {"reply_scope": "owner_dm_only"}))

    def test_config_accepts_both_scopes(self):
        with tempfile.TemporaryDirectory() as tmp:
            for scope in ("owner_dm_only",
                          "owner_dm_and_group_mention"):
                path = os.path.join(tmp, "config.toml")
                with open(path, "w", encoding="utf-8") as fh:
                    fh.write('[bridge]\nreply_scope = "%s"\n' % scope)
                self.assertEqual(scope,
                                 load_config(path)["reply_scope"])
            self.assertEqual("owner_dm_and_group_mention",
                             load_config(None)["reply_scope"])

    def test_pair_scope_sent_and_never_downgraded(self):
        calls = []

        class FakeApi:
            def rpc(self, name, params):
                calls.append(params)
                raise ServerNotReady(404, "PGRST202")

        cfg = {"device_label": "x",
               "reply_scope": "owner_dm_and_group_mention"}
        with self.assertRaises(RuntimeError) as ctx:
            pairing.pair_once(FakeApi(), cfg, log=lambda *a: None)
        self.assertIn("p_scope", str(ctx.exception))
        self.assertIn("downgrade", str(ctx.exception))
        self.assertEqual(1, len(calls))  # no silent retry
        self.assertEqual("owner_dm_and_group_mention",
                         calls[0]["p_scope"])

    def test_paused_keeps_keys_revoked_and_owner_change_clear(self):
        with tempfile.TemporaryDirectory() as tmp:
            state = State(tmp)
            state.set_owner("owner-1")
            state.set_group_key(GROUP, 1, KEY)
            original = main.health.self_status
            try:
                main.health.self_status = lambda api: {
                    "status": "paused", "owner_id": "owner-1",
                    "scope": "owner_dm_and_group_mention"}
                action, _ = main._status_action(
                    None, state, lambda *a: None)
                self.assertEqual("paused", action)
                self.assertEqual(KEY, state.group_key(GROUP, 1))
                main.health.self_status = lambda api: {
                    "status": "revoked", "owner_id": None,
                    "scope": "owner_dm_only"}
                action, _ = main._status_action(
                    None, state, lambda *a: None)
                self.assertEqual("stop", action)
                self.assertIsNone(state.group_key(GROUP, 1))
                state.set_group_key(GROUP, 1, KEY)
                main.health.self_status = lambda api: {
                    "status": "active", "owner_id": "someone-else",
                    "scope": "owner_dm_and_group_mention"}
                action, _ = main._status_action(
                    None, state, lambda *a: None)
                self.assertEqual("stop", action)
                self.assertIsNone(state.group_key(GROUP, 1))
            finally:
                main.health.self_status = original

    def test_muted_until(self):
        self.assertFalse(groups.is_muted({"muted_until": None}))
        self.assertTrue(groups.is_muted(
            {"muted_until": "2999-01-01T00:00:00Z"}))
        self.assertFalse(groups.is_muted(
            {"muted_until": "2000-01-01T00:00:00Z"}))
        self.assertTrue(groups.is_muted(None))


if __name__ == "__main__":
    unittest.main()
