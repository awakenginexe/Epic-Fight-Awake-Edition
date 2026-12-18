"""Count sampled render-thread tick stacks in a benchmark JFR recording."""
import argparse
from collections import Counter
from datetime import datetime
import json
from pathlib import Path
import subprocess


def events(stream):
    # jfr print emits a single JSON document; decode one event at a time to bound memory.
    decoder = json.JSONDecoder()
    buf = ''
    while '"events"' not in buf:
        chunk = stream.read(65536)
        if not chunk:
            raise ValueError('Missing JFR events array')
        buf += chunk
    buf = buf.split('"events"', 1)[1]
    while '[' not in buf:
        chunk = stream.read(65536)
        if not chunk:
            raise ValueError('Missing JFR events array')
        buf += chunk
    buf = buf.split('[', 1)[1]
    while True:
        buf = buf.lstrip(' \r\n\t,')
        if buf.startswith(']'):
            return
        try:
            event, end = decoder.raw_decode(buf)
        except ValueError:
            chunk = stream.read(65536)
            if not chunk:
                raise ValueError('Truncated JFR JSON')
            buf += chunk
            continue
        yield event
        buf = buf[end:]


def method(frame):
    value = frame['method']
    return value['type']['name'].replace('/', '.') + '.' + value['name']


def summarize(source, start_ms, end_ms):
    self_counts, inclusive, listeners = Counter(), Counter(), Counter()
    total = tick_count = truncated = bus_count = 0
    for event in source:
        if event.get('type') != 'jdk.ExecutionSample':
            continue
        values = event['values']
        stamp = datetime.fromisoformat(values['startTime']).timestamp() * 1000
        if not start_ms <= stamp < end_ms or (values.get('sampledThread') or {}).get('javaName') not in ('main', 'Render thread'):
            continue
        total += 1
        trace = values.get('stackTrace') or {}
        stack = [method(frame) for frame in trace.get('frames', [])]
        root = 'net.minecraft.client.Minecraft.m_91398_'
        if root not in stack:
            continue
        stack = stack[:stack.index(root) + 1]
        tick_count += 1
        truncated += bool(trace.get('truncated'))
        self_counts[stack[0]] += 1
        inclusive.update(set(stack))
        posts = [i for i, name in enumerate(stack) if name.startswith('net.minecraftforge.eventbus.EventBus.post')]
        if posts:
            bus_count += 1
            i = posts[0]
            callee = next((name for name in reversed(stack[:i])
                           if not name.startswith('net.minecraftforge.eventbus.')), '<unresolved>')
            listeners[callee] += 1
    return {'render_samples': total, 'tick_samples': tick_count, 'truncated_tick_stacks': truncated,
            'tick_self': self_counts.most_common(30), 'tick_inclusive': inclusive.most_common(30),
            'event_bus_tick_samples': bus_count, 'event_bus_nearest_nonbus_callees': listeners.most_common(30),
            'limitations': 'Samples are not timings or invocation counts. Inclusive rows overlap; recursion counts once per sample. Tick stacks truncated before the tick root are missed. EventBus nearest non-bus callees may be dispatch wrappers, not listener identities. Names are production mappings; this is not a full listener census.'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('run_dir', type=Path)
    parser.add_argument('--jfr', default='jfr')
    args = parser.parse_args()
    result = json.loads((args.run_dir / 'result.json').read_text(encoding='utf-8'))
    with subprocess.Popen([args.jfr, 'print', '--json', '--stack-depth', '64', '--events', 'jdk.ExecutionSample',
                           str(args.run_dir / 'recording.jfr')], stdout=subprocess.PIPE, encoding='utf-8') as proc:
        report = summarize(events(proc.stdout), result['sampleStartEpochMs'], result['sampleEndEpochMs'])
    if proc.returncode:
        raise SystemExit(proc.returncode)
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
