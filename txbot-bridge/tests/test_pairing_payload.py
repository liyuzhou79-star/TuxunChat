import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from txbot_bridge import pairing

SID = "123e4567-e89b-12d3-a456-426614174000"
CODE = "a" * 64


class PairingPayloadTest(unittest.TestCase):
    def test_build_and_parse(self):
        payload = pairing.build_pair_payload(SID, CODE)
        self.assertEqual(
            "tuxunchat://txbot/pair?v=1&sid=%s&code=%s" % (SID, CODE),
            payload)
        self.assertEqual((SID, CODE), pairing.parse_pair_payload(payload))

    def test_rejects_uppercase_and_extra_params(self):
        self.assertIsNone(pairing.parse_pair_payload(
            pairing.build_pair_payload(SID, CODE.upper())))
        self.assertIsNone(pairing.parse_pair_payload(
            pairing.build_pair_payload(SID, CODE) + "&x=1"))
        self.assertIsNone(pairing.parse_pair_payload("hello"))


if __name__ == "__main__":
    unittest.main()
