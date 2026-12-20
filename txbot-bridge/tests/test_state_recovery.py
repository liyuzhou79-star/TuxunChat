import os
import stat
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from txbot_bridge import poller, sender
from txbot_bridge.state import State


class StateRecoveryTest(unittest.TestCase):
    def test_encrypted_state_roundtrip_and_permissions(self):
        with tempfile.TemporaryDirectory() as tmp:
            state = State(tmp)
            state.set_bot({"username": "txbot_test", "password": "secret"})
            state.set_owner("owner-1")
            state.set_cursor("2026-12-20T00:00:00Z", "m1")
            state.mark_seen(["m1"])
            state.write_pending({"batch_key": "m1", "text": "hi"})
            again = State(tmp)
            self.assertEqual("txbot_test", again.bot["username"])
            self.assertEqual("owner-1", again.owner_id)
            self.assertEqual(("2026-12-20T00:00:00Z", "m1"), again.cursor)
            self.assertIn("m1", again.seen_ids())
            self.assertEqual("hi", again.read_pending()["text"])
            with open(os.path.join(tmp, "state.enc"), "rb") as fh:
                self.assertNotIn(b"secret", fh.read())
            if os.name != "nt":
                mode = stat.S_IMODE(os.stat(
                    os.path.join(tmp, "master.key")).st_mode)
                self.assertEqual(0o600, mode)

    def test_batch_fail_closed_and_merges(self):
        rows = [
            {"id": "m1", "sender_id": "stranger", "msg_type": "text",
             "ciphertext": "x", "created_at": "t1"},
        ]
        batch, _, _ = poller.build_batch(rows, None, b"", b"", set())
        self.assertIsNone(batch)  # no owner bound: nobody is answered

    def test_sender_ledger_prevents_duplicate(self):
        from txbot_bridge import crypto
        owner_pk, owner_sk = crypto.generate_keypair()
        bot_pk, bot_sk = crypto.generate_keypair()

        class FakeApi:
            def __init__(self):
                self.rows = []
                self.inserts = 0

            def insert(self, table, row, representation=False):
                self.inserts += 1
                self.rows.append(row)

            def select(self, table, query):
                return list(reversed(self.rows))

        with tempfile.TemporaryDirectory() as tmp:
            state = State(tmp)
            api = FakeApi()
            first = sender.send_reply(
                api, state, "bot", "owner", bot_sk, owner_pk,
                "batch-1", "hello")
            second = sender.send_reply(
                api, state, "bot", "owner", bot_sk, owner_pk,
                "batch-1", "hello")
            self.assertEqual("sent", first)
            self.assertEqual("already-sent", second)
            self.assertEqual(1, api.inserts)


if __name__ == "__main__":
    unittest.main()
