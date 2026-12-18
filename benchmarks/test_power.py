import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import compare
import power


class PowerTest(unittest.TestCase):
    def setUp(self):
        self.first = dict(plan='balanced-plan', ac=1, saver=0, selected_ac=power.BEST,
                          selected_dc='efficient', epoch_ms=0)
        self.history = dict(samples=[self.first, dict(self.first, epoch_ms=50), dict(self.first, epoch_ms=100)],
                            effective=[dict(epoch_ms=1, mode='max'), dict(epoch_ms=15, mode='game'),
                            dict(epoch_ms=90, mode='max')], supply=[], before=self.first,
                            end=dict(self.first, epoch_ms=100), after=self.first)

    def test_game_mode_is_normal_but_different_sample_modes_are_separate(self):
        self.assertEqual(compare.power_key(self.history, 20, 80)[-1], ['game'])
        self.assertNotEqual(compare.power_key(self.history, 20, 80), compare.power_key(self.history, 2, 10))

    def test_transient_events_invalidate_matching_endpoints(self):
        for field, value in [('ac', 0), ('ac', 255), ('plan', 'other'), ('selected_ac', 'eco'),
                             ('saver', 1), ('selected_dc', 'changed')]:
            self.history['samples'][1] = dict(self.first, epoch_ms=50, **{field: value})
            with self.assertRaises(ValueError):
                compare.power_key(self.history, 20, 80)
        self.history['samples'][1] = dict(self.first, epoch_ms=50)
        self.history['supply'] = [dict(source=1), dict(source=0)]
        with self.assertRaises(ValueError):
            compare.power_key(self.history, 20, 80)
        self.history['supply'] = []
        self.history['effective'][1]['mode'] = 'saver'
        with self.assertRaises(ValueError):
            compare.power_key(self.history, 20, 80)

    def test_restore_is_distinct_from_drift(self):
        original = dict(self.first, selected_ac='balanced')
        self.history.update(before=original, after=original)
        self.assertEqual(compare.power_key(self.history, 20, 80)[1], power.BEST)
        self.history['after'] = dict(original, plan='new')
        with self.assertRaises(ValueError):
            compare.power_key(self.history, 20, 80)

    def test_restore_only_our_ac_value_and_keep_failed_record(self):
        with tempfile.TemporaryDirectory() as directory:
            record = Path(directory) / 'recovery.json'
            for current in ('user-change', power.BEST):
                record.write_text(json.dumps(dict(original='prior', applied=power.BEST)))
                with patch('power.selected', return_value=current), patch('power.configure') as write:
                    if current == power.BEST:
                        write.side_effect = PermissionError()
                        with self.assertRaises(PermissionError):
                            power.recover(record)
                        self.assertTrue(record.exists())
                        write.side_effect = None
                        write.reset_mock()
                    power.recover(record)
                    if current == power.BEST:
                        write.assert_called_once_with('prior')
                    else:
                        write.assert_not_called()
                    self.assertFalse(record.exists())

    def test_comparison_rejects_settings_or_gpu_drift(self):
        for key in ('power', 'pack_sha256', 'heap_max', 'mods', 'gl', 'awake_profile'):
            with patch('compare.row', side_effect=[({key: 'a'}, {}), ({key: 'b'}, {})]):
                with self.assertRaisesRegex(ValueError, key):
                    compare.compare(['first', 'second'])

    def test_stock_and_profile_exceptions_stay_narrow(self):
        def trial(profile, jar='awake', official='same', **options):
            return (dict(awake_profile=profile, awake_options=options, mods={'official': official}),
                    dict(sha256=jar))
        def match(a, b, **mode):
            with patch('compare.row', side_effect=[a, b]):
                return compare.compare(['a', 'b'], **mode)
        self.assertEqual(len(match(trial(None, 'same'), trial('High'), stock_high=True)), 2)
        self.assertEqual(len(match(trial('High'), trial('Low-end'), profiles=True)), 2)
        with self.assertRaisesRegex(ValueError, 'mods'):
            match(trial(None), trial('High', official='other'), stock_high=True)
        with self.assertRaisesRegex(ValueError, 'profile'):
            match(trial(None), trial('Low-end'), stock_high=True)
        with self.assertRaisesRegex(ValueError, 'sha256'):
            match(trial('High'), trial('Low-end', jar='other'), profiles=True)
        with self.assertRaisesRegex(ValueError, 'awake_options'):
            match(trial('High'), trial('Low-end', gpuSafety=False), profiles=True)
