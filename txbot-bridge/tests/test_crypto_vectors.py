"""Shared interop vectors: the Android app unit test
(MessageCryptoTest.txbotBridgeVectors) decrypts these exact
payloads with Lazysodium; this suite decrypts them with PyNaCl.
Keys below are test-only, published on purpose.
"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from txbot_bridge import crypto

ALICE_PK = "B6N8vBQgk8i3VdwbEOhstCY3StFqqFPtC9/AsrhtHHw="
ALICE_SK = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA="
BOB_PK = "WGmv9FBUlzLLqu1eXfmzCm2jHLDldCutWtShp2jxpns="
BOB_SK = "ISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0+P0A="
NONCE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYX"
V1 = ("v1:AAECAwQFBgcICQoLDA0ODxAREhMUFRYX:"
      "qgkAZ80qm7Epf0f0jDm4uEatmTYuHZloaxT0iN8qdNEZZQ==")
GROUP_KEY = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVpbXF1eX2A="
GV1 = ("gv1:1:GBkaGxwdHh8gISIjJCUmJygpKissLS4v:"
       "v65UnJlxlL4nx9uTlB7ib4xu/E441uO2/QMLcHV6IqIuNg==")
GW1 = ("gw1:MDEyMzQ1Njc4OTo7PD0+P0BBQkNERUZH:"
       "IIJLF5gwKtYjnqdo9EFJYgdU8uAStF3nZ3ItcV2w7YMpgHeMX6u8FL1Qc0m2nAfB")
PLAIN = "TXBot 互测 hello"


class CryptoVectorsTest(unittest.TestCase):
    def test_v1_vector_decrypts(self):
        self.assertEqual(
            PLAIN,
            crypto.decrypt_text(V1, crypto.unb64(BOB_SK),
                                crypto.unb64(ALICE_PK)))

    def test_v1_vector_reproduces(self):
        payload = crypto.encrypt_text(
            PLAIN, crypto.unb64(ALICE_SK), crypto.unb64(BOB_PK),
            nonce=crypto.unb64(NONCE))
        self.assertEqual(V1, payload)

    def test_v1_wrong_key_is_none(self):
        self.assertIsNone(crypto.decrypt_text(
            V1, crypto.unb64(ALICE_SK), crypto.unb64(ALICE_PK)))

    def test_gv1_vector_decrypts(self):
        self.assertEqual(
            PLAIN,
            crypto.decrypt_group_text(GV1, crypto.unb64(GROUP_KEY)))

    def test_gw1_vector_unwraps(self):
        self.assertEqual(
            crypto.unb64(GROUP_KEY),
            crypto.unwrap_group_key(GW1, crypto.unb64(BOB_SK),
                                    crypto.unb64(ALICE_PK)))

    def test_envelope_roundtrip(self):
        self.assertEqual("hello", crypto.encode_envelope("hello"))
        body, mentions, kind = crypto.decode_envelope(
            crypto.encode_envelope("hi", ["u1"]))
        self.assertEqual(("hi", ["u1"], None), (body, mentions, kind))
        self.assertEqual(("raw", [], None),
                         crypto.decode_envelope("raw"))


if __name__ == "__main__":
    unittest.main()
