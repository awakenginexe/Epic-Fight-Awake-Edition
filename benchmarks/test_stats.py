import unittest
from unittest.mock import patch
from stats import power_scheme, summarize

class StatsTest(unittest.TestCase):
    @patch('stats.os.name', 'nt')
    @patch.dict('stats.os.environ', SystemRoot='C:/Windows')
    @patch('stats.subprocess.check_output')
    def test_power_scheme_ignores_localized_text_and_missing_counter(self, read):
        read.return_value = b'\xff: 381B4222-F694-41F0-9685-FF5BB260DF2E  (name)'
        self.assertEqual(power_scheme(), '381b4222-f694-41f0-9685-ff5bb260df2e')
        read.return_value = b'unavailable'
        self.assertIsNone(power_scheme())
        read.side_effect = OSError()
        self.assertIsNone(power_scheme())

    def test_frame_durations(self):
        result = summarize([10, 10, 10, 20], 'frame')
        self.assertEqual(result['fps'], 80)
        self.assertEqual(result['p99_ms'], 20)
        self.assertEqual(result['one_percent_low_fps'], 50)
    def test_ticks(self):
        result = summarize([25, 50, 100], 'tick')
        self.assertAlmostEqual(result['mspt'], 175/3)
        self.assertAlmostEqual(result['tps'], 1000/(175/3))
    def test_empty_or_invalid(self):
        for data in ([], [0], [-1]):
            with self.assertRaises(ValueError): summarize(data, 'frame')

if __name__ == '__main__': unittest.main()
