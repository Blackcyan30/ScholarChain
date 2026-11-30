import unittest

from support import Case, common


class CommonTest(Case):
    def test_wilson_known_value(self):
        low, high = common.wilson(9, 10)
        self.assertAlmostEqual(low, 0.5958, places=4)
        self.assertAlmostEqual(high, 0.9821, places=4)
        self.assertIsNone(common.wilson(0, 0))

    def test_bootstrap_is_deterministic_and_brackets_the_mean(self):
        values = [0.0, 1.0, 1.0, 0.5, 0.25, 1.0]
        first, second = common.bootstrap(values), common.bootstrap(values)
        self.assertEqual(first, second)
        mean, (low, high) = first
        self.assertAlmostEqual(mean, sum(values) / 6)
        self.assertLessEqual(low, mean)
        self.assertGreaterEqual(high, mean)
        self.assertEqual(common.bootstrap([0.5]), (0.5, None))

    def test_t_interval_two_runs(self):
        mean, (low, high) = common.t_interval([1.0, 3.0])
        self.assertEqual(mean, 2.0)
        self.assertAlmostEqual(high - mean, 12.706 * 2 ** 0.5 / 2 ** 0.5, places=3)

    def test_seal_refuses_a_changed_file(self):
        directory = self.tmp / "raw"
        directory.mkdir()
        (directory / "a.jsonl").write_text('{"x": 1}\n')
        import seal
        seal.seal(directory, ["a.jsonl"], data_class=common.REPLAY)
        self.assertEqual(common.verify(directory, ("a.jsonl",))[0], common.REPLAY)
        (directory / "a.jsonl").write_text('{"x": 2}\n')
        with self.assertRaises(common.Refused):
            common.verify(directory, ("a.jsonl",))
        with self.assertRaises(common.Refused):
            seal.seal(directory, ["a.jsonl"])

    def test_percentile_nearest_rank(self):
        self.assertEqual([common.percentile(range(1, 101), p) for p in (50, 95, 99)],
                         [50, 95, 99])


if __name__ == "__main__":
    unittest.main()
