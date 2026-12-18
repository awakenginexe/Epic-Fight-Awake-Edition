import io
import json
import unittest
from tick_samples import events, summarize


def event(names, time='2026-01-01T00:00:00Z', thread='Render thread', truncated=False):
    return {'type': 'jdk.ExecutionSample', 'values': {'startTime': time, 'sampledThread': {'javaName': thread},
            'stackTrace': {'truncated': truncated, 'frames': [{'method': {'type': {'name': n.rsplit('.', 1)[0]},
                                                                         'name': n.rsplit('.', 1)[1]}} for n in names]}}}


class TickSamplesTest(unittest.TestCase):
    def test_window_threads_recursion_and_bus(self):
        root = 'net.minecraft.client.Minecraft.m_91398_'
        sample = event(['mod.Listener.run', 'mod.Listener.run', 'net.minecraftforge.eventbus.Dispatch.invoke', 'net.minecraftforge.eventbus.EventBus.post', root, 'launcher.run'], truncated=True)
        data = [sample, event([root], thread='Server thread'), event([root], time='2026-01-01T00:00:01Z')]
        start = 1767225600000
        result = summarize(events(io.StringIO(json.dumps({'recording': {'events': data}}))), start, start + 1000)
        self.assertEqual(result['tick_samples'], 1)
        self.assertEqual(result['truncated_tick_stacks'], 1)
        self.assertIn(('mod.Listener.run', 1), result['tick_inclusive'])
        self.assertNotIn(('launcher.run', 1), result['tick_inclusive'])
        self.assertEqual(result['event_bus_nearest_nonbus_callees'], [('mod.Listener.run', 1)])

    def test_truncated_json_rejected(self):
        with self.assertRaises(ValueError):
            list(events(io.StringIO('{"events": [{')))


if __name__ == '__main__':
    unittest.main()
