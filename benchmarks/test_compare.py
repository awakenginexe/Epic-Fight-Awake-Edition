import unittest
from unittest.mock import patch

import compare
import readiness


class CompareAndReadinessTest(unittest.TestCase):
    def test_ceiling_keeps_common_options_and_rejects_mixed_artifacts(self):
        def trial(variant, official='stock', candidate='awake', compute='off'):
            mods = {'probe.jar': 'probe'}
            if variant != 'A':
                mods['ef.jar'] = official
            return (dict(mods=mods, awake_profile='High' if variant == 'F' else None,
                         awake_options={'computeSkinning': compute}),
                    dict(variant=variant, official_jar='ef.jar', sha256=candidate))

        def run(last):
            with patch.object(compare, 'row', side_effect=[trial('A'), trial('B'), trial('F'), last]):
                return compare.compare(range(4), allow_no_ef=True)

        self.assertEqual(4, len(run(trial('F'))))
        for changed in (trial('F', official='other'), trial('F', candidate='other'), trial('F', compute='on')):
            with self.assertRaises(ValueError):
                run(changed)

    def test_recovery_metrics_valid_and_preliminary(self):
        a = [{'fps': 80.0, 'mean_ms': 12.5, 'variant': 'A', 'gc': {'gc_regime': 'young-only'}}]
        b = [{'fps': 40.0, 'mean_ms': 25.0, 'variant': 'B', 'gc': {'gc_regime': 'young-only'}}]
        x = [
            {'fps': 64.0, 'mean_ms': 15.625, 'variant': 'F', 'gc': {'gc_regime': 'young-only'}},
            {'fps': 64.0, 'mean_ms': 15.625, 'variant': 'F', 'gc': {'gc_regime': 'concurrent'}},
        ]
        rec = compare.recovery_metrics(a, b, x)
        self.assertAlmostEqual(60.0, rec['fps_recovery_pct'])
        self.assertAlmostEqual(75.0, rec['frametime_recovery_pct'])
        self.assertTrue(rec['preliminary'])
        self.assertTrue(rec['gc_regime_mismatch'])

    def test_recovery_rejects_near_zero_denominator(self):
        a = [{'fps': 40.1, 'mean_ms': 24.94, 'variant': 'A'}]
        b = [{'fps': 40.0, 'mean_ms': 25.00, 'variant': 'B'}]
        x = [{'fps': 62.0, 'mean_ms': 16.13, 'variant': 'F'}]
        with self.assertRaises(ValueError):
            compare.recovery_metrics(a, b, x)

    def test_readiness_evaluation_checks_memory_java_and_power(self):
        ok = readiness.evaluate_once(
            probe_power=lambda: {'ac': 1, 'saver': 0, 'suspended': False, 'pending': False},
            probe_host=lambda: {'free_mb': 6000.0, 'disk_free_gb': 20.0, 'cpu_pct': 5.0,
                                'pages_input_sec': 10.0, 'java_processes': 0, 'gpus': [{'name': 'RTX', 'status': 'OK'}]},
        )
        self.assertTrue(ok['ready'])
        self.assertTrue(ok['settled'])

        busy = readiness.evaluate_once(
            probe_power=lambda: {'ac': 1, 'saver': 0, 'suspended': False, 'pending': False},
            probe_host=lambda: {'free_mb': 6000.0, 'disk_free_gb': 20.0, 'cpu_pct': 32.0,
                                'pages_input_sec': 10.0, 'java_processes': 0, 'gpus': []},
        )
        self.assertTrue(busy['ready'])
        self.assertFalse(busy['settled'])

        bad = readiness.evaluate_once(
            probe_power=lambda: {'ac': 0, 'saver': 1, 'suspended': False, 'pending': False},
            probe_host=lambda: {'free_mb': 3000.0, 'disk_free_gb': 2.0, 'cpu_pct': 5.0,
                                'pages_input_sec': 10.0, 'java_processes': 1, 'gpus': []},
        )
        self.assertFalse(bad['ready'])
        self.assertGreaterEqual(len(bad['errors']), 5)


if __name__ == '__main__':
    unittest.main()
