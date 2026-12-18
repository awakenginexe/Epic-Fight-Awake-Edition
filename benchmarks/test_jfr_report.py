from pathlib import Path
from datetime import datetime, timedelta, timezone
import tempfile
import unittest

from jfr_report import analyze_alternation, frame_profile, gc_adjusted_frames, phase_summary, render_work, seconds, tail_gc_overlap


class FrameProfileTest(unittest.TestCase):
    def test_only_exclusive_intervals_are_summed(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            (folder / 'frames.csv').write_text('frametime_ms\n1\n3\n')
            profile = folder / 'profile.csv'
            header = 'balanced,cpu_ns,TICK_ns,TICK_calls,TICK_queries,OTHER_ns,OTHER_calls,OTHER_queries\n'
            body = '1,0,0,0,0,1000000,0,0\n1,4000000,2000000,1,10,1000000,0,0\n'
            profile.write_text(header + body)
            summary = frame_profile(folder)
            self.assertEqual(1, summary['slowest_with_tick'])
            self.assertEqual(2, summary['thread_cpu_ms_per_frame'])
            self.assertEqual(dict(ms=1, slowest_ms=2, calls=0.5, queries=5), summary['exclusive_per_frame']['TICK'])
            for bad in ('', '0' + body[1:], body.replace('2000000', '3000000'), body.splitlines()[0]):
                profile.write_text(header + bad)
                with self.assertRaises(ValueError):
                    frame_profile(folder)


class DedicatedTicksTest(unittest.TestCase):
    def test_individual_ticks_are_separate_from_rolling_averages(self):
        start = datetime.now(timezone.utc)
        events = [dict(type='awake.ServerTick', values=dict(startTime=start.isoformat(), duration=d))
                  for d in ('PT0.001S', 'PT0.004S')]
        result = phase_summary(events, start, start + timedelta(seconds=1))
        self.assertIsNone(result['rolling_tick_ms'])
        self.assertEqual(result['individual_tick_ms']['p99_ms'], 4)
        self.assertNotIn('tps', result['individual_tick_ms'])


class JfrReportTest(unittest.TestCase):
    def test_retained_rate_includes_bypasses(self):
        event = {'type': 'awake.RenderWork', 'values': {'startTime': '2026-01-01T00:00:02Z', 'windowNanos': 'PT1S',
                 'skinNanos': 'PT0S', 'poseNanos': 'PT0S', 'eligiblePoseNanos': 'PT0S',
                 'retainedBodyHits': 6, 'retainedBodyBuilds': 3, 'retainedBodyBypasses': 1, 'retainedBodyConflicts': 2}}
        work = render_work([event], datetime.fromisoformat('2026-01-01T00:00:00+00:00'))
        self.assertEqual(work['retainedBodyHitRate'], 0.6)
        self.assertEqual(work['retainedBodyConflicts'], 2)

    def test_feedback_and_sorted_triangle_diagnostics_use_complete_windows(self):
        event = {'type': 'awake.RenderWork', 'values': {'startTime': '2026-01-01T00:00:03Z', 'windowNanos': 'PT1S',
                 'skinNanos': 'PT0S', 'poseNanos': 'PT0S', 'eligiblePoseNanos': 'PT0S', 'feedbackDraws': 64,
                 'layoutPeak': 5, 'layoutHits': 180, 'itemKeyLookups': 256, 'itemKeySamples': 2,
                 'itemKeyNanos': 'PT0.00000008S'}}
        batches = [{'type': 'awake.SortedTriangles', 'values': {'startTime': second, 'windowNanos': 'PT1S',
                    'renderType': 'entity_translucent', 'batches': 5, 'triangles': 30}}
                   for second in ('2026-01-01T00:00:01Z', '2026-01-01T00:00:02Z', '2026-01-01T00:00:03Z')]
        work = render_work([event, event, *batches], datetime.fromisoformat('2026-01-01T00:00:01+00:00'))
        self.assertEqual(work['feedbackDraws'], 128)
        self.assertEqual(work['layoutPeak'], 5)
        self.assertEqual(work['layoutHits'], 360)
        self.assertEqual(work['itemKeyLookups'], 512)
        self.assertEqual(work['sampledItemKeyNs'], 40)
        self.assertEqual(work['sortedTriangleBatchesByType'], {'entity_translucent': 10})
        self.assertEqual(work['sortedTrianglesByType'], {'entity_translucent': 60})

    def test_duration(self):
        self.assertEqual(seconds('PT0.0077992S'), .0077992)
        self.assertEqual(seconds('PT0S'), 0)
        self.assertEqual(seconds('PT1M2.5S'), 62.5)
        with self.assertRaises(ValueError): seconds('bogus')

    def test_gc_overlap_uses_the_slowest_frame_interval(self):
        event = {'type': 'jdk.GCPhasePause', 'values': {'startTime': '1970-01-01T00:00:00.090Z', 'duration': 'PT0.02S'}}
        with tempfile.TemporaryDirectory() as temp:
            frames = Path(temp) / 'frames.csv'
            frames.write_text('frametime_ms,frame_end_epoch_ms\n1,120\n30,100\n', encoding='utf-8')
            self.assertEqual(tail_gc_overlap([event], frames),
                             {'slowest_frames': 1, 'frames_overlapping_gc': 1, 'overlap_ms': 10.0})
            frames.write_text('frametime_ms\n30\n', encoding='utf-8')
            self.assertIsNone(tail_gc_overlap([event], frames))

    def test_gc_regime_classification_and_adjusted_low(self):
        start = datetime.fromisoformat('1970-01-01T00:00:00+00:00')
        end = start + timedelta(seconds=1)
        young_events = [
            {'type': 'jdk.GarbageCollection', 'values': {'startTime': '1970-01-01T00:00:00.100Z', 'gcId': 1, 'name': 'G1New', 'sumOfPauses': 'PT0.002S'}},
            {'type': 'jdk.G1GarbageCollection', 'values': {'startTime': '1970-01-01T00:00:00.100Z', 'gcId': 1, 'type': 'Normal'}},
            {'type': 'jdk.GCHeapSummary', 'values': {'startTime': '1970-01-01T00:00:00.100Z', 'gcId': 1, 'when': 'Before GC', 'heapUsed': 2_000_000_000}},
            {'type': 'jdk.GCHeapSummary', 'values': {'startTime': '1970-01-01T00:00:00.102Z', 'gcId': 1, 'when': 'After GC', 'heapUsed': 1_500_000_000}},
        ]
        young_summary = phase_summary(young_events, start, end)
        self.assertEqual('young-only', young_summary['gc_regime'])
        self.assertEqual(2.0, young_summary['gc_max_pause_ms'])
        self.assertEqual(0, young_summary['gc_concurrent_starts'])
        self.assertEqual(1_500_000_000, young_summary['gc_heap_after_mean_bytes'])

        mixed_events = young_events + [
            {'type': 'jdk.GarbageCollection', 'values': {'startTime': '1970-01-01T00:00:00.500Z', 'gcId': 2, 'name': 'G1New', 'sumOfPauses': 'PT0.015S'}},
            {'type': 'jdk.G1GarbageCollection', 'values': {'startTime': '1970-01-01T00:00:00.500Z', 'gcId': 2, 'type': 'Mixed'}},
            {'type': 'jdk.GCPhasePause', 'values': {'startTime': '1970-01-01T00:00:00.495Z', 'duration': 'PT0.015S'}},
        ]
        mixed_summary = phase_summary(mixed_events, start, end)
        self.assertEqual('concurrent', mixed_summary['gc_regime'])
        self.assertEqual(1, mixed_summary['gc_mixed_count'])
        self.assertEqual(15.0, mixed_summary['gc_max_pause_ms'])

        with tempfile.TemporaryDirectory() as temp:
            frames = Path(temp) / 'frames.csv'
            frames.write_text('frametime_ms,frame_end_epoch_ms\n10,100\n10,110\n40,515\n', encoding='utf-8')
            adj = gc_adjusted_frames(mixed_events, frames)
            self.assertEqual(1, adj['gc_overlapping_frames'])
            self.assertAlmostEqual(25.0, adj['raw_one_percent_low_fps'])
            self.assertAlmostEqual(100.0, adj['gc_excluded_one_percent_low_fps'])

    def test_analyze_alternation_excludes_transitions_and_splits_ticks(self):
        with tempfile.TemporaryDirectory() as temp:
            d = Path(temp)
            (d / 'frames.csv').write_text(
                'frametime_ms,frame_end_epoch_ms,block_id,tick_mask,transition\n'
                '50,100,0,ALL,1\n'
                '10,110,0,ALL,0\n'
                '20,130,0,ALL,0\n'
                '15,145,1,NO_PEHKUI,0\n',
                encoding='utf-8',
            )
            (d / 'profile.csv').write_text(
                'balanced,cpu_ns,TICK_ns,TICK_calls,TICK_queries,OTHER_ns,OTHER_calls,OTHER_queries\n'
                '1,0,0,0,0,50000000,0,0\n'
                '1,0,0,0,0,10000000,0,0\n'
                '1,0,5000000,1,0,15000000,0,0\n'
                '1,0,0,0,0,15000000,0,0\n',
                encoding='utf-8',
            )
            alt = analyze_alternation(d)
            self.assertEqual(2, alt['masks']['ALL']['frames'])
            self.assertAlmostEqual(15.0, alt['masks']['ALL']['mean_ms'])
            self.assertAlmostEqual(20.0, alt['masks']['ALL']['with_tick_ms'])
            self.assertAlmostEqual(10.0, alt['masks']['ALL']['without_tick_ms'])
            self.assertEqual(1, alt['masks']['NO_PEHKUI']['frames'])


if __name__ == '__main__': unittest.main()
