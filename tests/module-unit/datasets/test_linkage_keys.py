"""Unit tests for datasets/scripts/linkage_keys.py (standard library only).

Run: python3 -I tests/module-unit/datasets/test_linkage_keys.py
The fold rules mirror modules/core ExternalIds.scala: A-Z only, never Unicode case maps.
"""
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[3] / "datasets" / "scripts"))
import linkage_keys as lk  # noqa: E402

KELVIN = "K"  # lowercases to "k"
LONG_S = "ſ"  # uppercases to "S"
DOTLESS_I = "ı"  # uppercases to "I"
DOTTED_I = "İ"  # lowercases to two characters


class DoiTests(unittest.TestCase):
    def test_url_and_scheme_and_case(self):
        self.assertEqual(lk.normalize_doi("HTTPS://DOI.ORG/10.1109/DAC18072.2020.9218722"),
                         "10.1109/dac18072.2020.9218722")
        self.assertEqual(lk.normalize_doi(" DOI:10.1000/ABC "), "10.1000/abc")

    def test_non_ascii_letters_kept(self):
        self.assertEqual(lk.normalize_doi("10.1000/ÉX"), "10.1000/Éx")

    def test_unicode_case_fold_does_not_match_prefix(self):
        # the dotted capital I lowercases to "i" + U+0307, so "DOI:" must not be a scheme
        with self.assertRaises(ValueError):
            lk.normalize_doi("do" + DOTTED_I + ":10.1000/abc")


class OrcidTests(unittest.TestCase):
    def test_url_and_x(self):
        self.assertEqual(lk.normalize_orcid("https://ORCID.org/0000-0002-1825-0097"),
                         "0000-0002-1825-0097")
        self.assertEqual(lk.normalize_orcid("0000-0002-9079-593x"), "0000-0002-9079-593X")

    def test_rejects(self):
        for bad in ("0000000218250097", "0000-0002-1825-0098"):
            with self.assertRaises(ValueError):
                lk.normalize_orcid(bad)


class OpenAlexTests(unittest.TestCase):
    def test_forms(self):
        self.assertEqual(lk.normalize_openalex("https://openalex.org/works/w2064053341", "W"),
                         "W2064053341")
        self.assertEqual(lk.normalize_openalex("HTTP://OPENALEX.ORG/A5023888391", "A"),
                         "A5023888391")

    def test_leading_zero_rejected_not_stripped(self):
        for bad in ("W0123", "W0"):
            with self.assertRaises(ValueError):
                lk.normalize_openalex(bad)

    def test_unicode_letters_are_not_folded(self):
        with self.assertRaises(ValueError):
            lk.normalize_openalex(LONG_S + "123")  # str.upper() would give S123
        with self.assertRaises(ValueError):
            lk.normalize_openalex(DOTLESS_I + "123")
        # Kelvin sign lowercases to "k": WORKS/ must not match works/
        with self.assertRaises(ValueError):
            lk.normalize_openalex("https://openalex.org/WOR" + KELVIN + "S/W123")


class DblpKeyTests(unittest.TestCase):
    def test_keys(self):
        self.assertEqual(lk.normalize_dblp_key(" conf/kdd/SmithJ19 "), "conf/kdd/SmithJ19")
        self.assertEqual(lk.normalize_dblp_key("ms/Brown92"), "ms/Brown92")

    def test_rejects(self):
        for bad in ("homepages/s/Smith", "conf", "conf//x", "Conf/x", "conf/a b"):
            with self.assertRaises(ValueError):
                lk.normalize_dblp_key(bad)


if __name__ == "__main__":
    unittest.main()
