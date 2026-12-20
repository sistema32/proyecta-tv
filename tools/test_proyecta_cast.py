"""Tests for proyecta_cast.py's Sunshine pairing helpers. Run: python3 -m unittest discover tools"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from proyecta_cast import find_pending_pairing, pin_request_body  # noqa: E402


class FindPendingPairingTest(unittest.TestCase):
    def test_matches_tv_address(self):
        pairings = [
            {"id": "a", "address": "10.0.0.5"},
            {"id": "b", "address": "::ffff:10.0.0.7"},
        ]
        self.assertEqual(find_pending_pairing(pairings, "10.0.0.7"), "b")

    def test_single_request_is_ours(self):
        self.assertEqual(find_pending_pairing([{"id": "x", "address": "fe80::1"}], "10.0.0.7"), "x")

    def test_ambiguous_or_empty(self):
        pairings = [{"id": "a", "address": "10.0.0.5"}, {"id": "b", "address": "10.0.0.6"}]
        self.assertIsNone(find_pending_pairing(pairings, "10.0.0.7"))
        self.assertIsNone(find_pending_pairing([], "10.0.0.7"))


class PinRequestBodyTest(unittest.TestCase):
    def test_current_api(self):
        self.assertEqual(pin_request_body("abc", "1234", "PC"), {"pairing_id": "abc", "pin": "1234", "name": "PC"})

    def test_legacy_api(self):
        self.assertEqual(pin_request_body(None, "1234", "PC"), {"pin": "1234", "name": "PC"})
        self.assertEqual(pin_request_body("", "1234", "PC"), {"pin": "1234", "name": "PC"})


if __name__ == "__main__":
    unittest.main()
