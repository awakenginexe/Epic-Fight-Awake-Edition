"""Summarize JFR data over a native client or dedicated server benchmark window."""
import argparse
from bisect import bisect_left
from collections import Counter, defaultdict
import csv
from datetime import datetime, timedelta, timezone
import json
import math
import os
import re
import shutil
import statistics
import subprocess
from pathlib import Path
from stats import summarize


def default_jfr():
    candidates = []
    if 'JAVA_HOME' in os.environ:
        candidates.append(Path(os.environ['JAVA_HOME']) / 'bin' / ('jfr.exe' if os.name == 'nt' else 'jfr'))
    which = shutil.which('jfr')
    if which:
        candidates.append(Path(which))
    candidates.extend([
        Path(r'C:\Program Files\Java\jdk-17\bin\jfr.exe'),
        Path(r'D:\AwakeLauncher\AwakeLauncherData\java\awake-temurin-17-97e7b6c757a9075e00ae993e169420c6\bin\jfr.exe'),
    ])
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    return candidates[-1]


JFR = default_jfr()


def seconds(value):
    match = re.fullmatch(r'PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?', value)
    if not match or not any(match.groups()):
        raise ValueError(f'Unsupported duration {value}')
    hours, minutes, secs = match.groups()
    return 3600 * int(hours or 0) + 60 * int(minutes or 0) + float(secs or 0)


def read_events(recording, jfr=JFR, hotspots=False):
    events = ('minecraft.ServerTickTime,jdk.GarbageCollection,jdk.G1GarbageCollection,jdk.ObjectAllocationSample,'
              'jdk.CPULoad,jdk.Compilation,jdk.GCHeapSummary,minecraft.PacketSent,minecraft.PacketReceived,'
              'jdk.GCPhasePause,awake.ServerTick,awake.RenderWork,awake.ComputeOutputRelease,awake.SortedTriangles')
    if hotspots:
        events += ',jdk.ExecutionSample'
    cmd = [str(jfr), 'print', '--json', '--stack-depth', '1' if hotspots else '0', '--events', events,
           str(recording)]
    return json.loads(subprocess.run(cmd, capture_output=True, text=True, encoding='utf-8',
                                     check=True).stdout)['recording']['events']


def render_work(selected, start):
    counts = ('frames', 'limitedFrames', 'skinDraws', 'vertexHits', 'vertexMisses', 'paletteJoints', 'cpuBypasses',
              'fullPoses', 'eligiblePoseSamples', 'reusedPoses', 'walkPoseSamples', 'walkPoseReuses',
              'gpuDraws', 'gpuFallbacks', 'feedbackDraws', 'feedbackFallbacks', 'reusedSortCenters', 'skippedTrims',
              'uploadedMatrices', 'retainedMatrices', 'reusedPositions', 'reusedNormals', 'reusedUniforms',
              'retainedBodyHits', 'retainedBodyBuilds', 'retainedBodyBypasses', 'retainedBodyConflicts', 'lightweightMobs',
              'armorPassHits', 'armorPassBuilds', 'armorPassBypasses', 'atlasUvHits', 'atlasUvBuilds', 'atlasDraws',
              'trimLookupHits', 'trimLookupMisses', 'compiledSkinDraws', 'interpolatedPoses',
              'streamDraws', 'streamFallbacks', 'geometryHits',
              'itemQuads', 'itemDelegateQuads', 'liveItemKeys', 'itemKeyLookups', 'itemKeySamples',
              'layoutHits', 'layoutCaptures', 'layoutEvictions', 'layoutChanges', 'layoutDynamic',
              'layoutOversize', 'layoutInvalid', 'bulkUnavailable', 'bulkConsumer', 'bulkFormat',
              'bulkDraws', 'bulkCorners', 'bulkFallbacks', 'indexedDraws', 'indexedVertices', 'indexedCorners',
              'indexedEdges', 'indexedSamples', 'indexedFullSamples', 'indexedTriangles', 'indexedSortKeys',
              'pehkuiGetHits', 'pehkuiGetMisses', 'pehkuiScaleHits', 'pehkuiScaleNegHits', 'pehkuiScaleStores',
              'pehkuiTickSkips', 'tickGuardCalls', 'biomeGuardSkipped', 'biomeGuardSectionSkipped',
              'biomeGuardFallthrough', 'biomeGuardIncompat', 'layerPlanHits', 'layerPlanRebuilds',
              'layerPlanFallbacks', 'heldItemBulkQuads', 'heldItemFallbackQuads')
    times = ('windowNanos', 'skinNanos', 'poseNanos', 'eligiblePoseNanos')
    windows = [e['values'] for e in selected if e['type'] == 'awake.RenderWork'
               and datetime.fromisoformat(e['values']['startTime'])
               - timedelta(seconds=seconds(e['values']['windowNanos'])) >= start]
    if not windows:
        return None
    total = {key: sum(e.get(key, 0) for e in windows) for key in counts}
    total['layoutPeak'] = max(e.get('layoutPeak', 0) for e in windows)
    total.update({key.removesuffix('Nanos') + 'Ms': 1000 * sum(seconds(e[key]) for e in windows) for key in times})
    if total['itemKeySamples']:
        total['sampledItemKeyNs'] = 1e9 * sum(seconds(e['itemKeyNanos']) for e in windows) / total['itemKeySamples']
    if total['eligiblePoseSamples']:
        total['estimatedAvoidedPoseMs'] = total['eligiblePoseMs'] * total['reusedPoses'] / total['eligiblePoseSamples']
    attempts = total['retainedBodyHits'] + total['retainedBodyBuilds'] + total['retainedBodyBypasses']
    if attempts:
        total['retainedBodyHitRate'] = total['retainedBodyHits'] / attempts
    sorted_batches = Counter()
    sorted_triangles = Counter()
    for event in selected:
        if event['type'] != 'awake.SortedTriangles':
            continue
        value = event['values']
        if datetime.fromisoformat(value['startTime']) - timedelta(seconds=seconds(value['windowNanos'])) >= start:
            sorted_batches[value['renderType']] += value['batches']
            sorted_triangles[value['renderType']] += value['triangles']
    if sorted_batches:
        total['sortedTriangleBatchesByType'] = dict(sorted_batches)
        total['sortedTrianglesByType'] = dict(sorted_triangles)
    return total


def frame_profile(run_dir):
    with (run_dir / 'frames.csv').open(newline='', encoding='utf-8') as stream:
        times = [float(row['frametime_ms']) for row in csv.DictReader(stream)]
    with (run_dir / 'profile.csv').open(newline='', encoding='utf-8') as stream:
        rows = [{k: int(v) for k, v in row.items()} for row in csv.DictReader(stream)]
    if not rows or len(rows) != len(times):
        raise ValueError('Profile must contain one row per measured interval')
    scopes = [k[:-3] for k in rows[0] if k.endswith('_ns') and k != 'cpu_ns']
    for ms, row in zip(times, rows):
        elapsed = [row[name + '_ns'] for name in scopes]
        if (row['balanced'] != 1 or min(elapsed) < 0 or sum(elapsed) != round(ms * 1e6)):
            raise ValueError('Unbalanced or misaligned frame profile')
    tail = sorted(range(len(rows)), key=times.__getitem__, reverse=True)[:math.ceil(len(rows) * 0.01)]
    ticks = [i for i, row in enumerate(rows) if row['TICK_calls']]
    others = [ms for ms, row in zip(times, rows) if not row['TICK_calls']]
    cpu = [row['cpu_ns'] for row in rows]
    return {
        'frames': len(rows), 'tick_frames': len(ticks), 'slowest_frames': len(tail),
        'slowest_with_tick': sum(rows[i]['TICK_calls'] > 0 for i in tail),
        'with_tick_ms': statistics.mean(times[i] for i in ticks) if ticks else None,
        'without_tick_ms': statistics.mean(others) if others else None,
        'thread_cpu_ms_per_frame': statistics.mean(cpu) / 1e6 if min(cpu) >= 0 else None,
        'exclusive_per_frame': {
            name: {'ms': statistics.mean(row[name + '_ns'] for row in rows) / 1e6,
                   'slowest_ms': statistics.mean(rows[i][name + '_ns'] for i in tail) / 1e6,
                   'calls': statistics.mean(row[name + '_calls'] for row in rows),
                   'queries': statistics.mean(row[name + '_queries'] for row in rows)}
            for name in scopes
        },
    }


def tail_gc_overlap(events, frames_csv):
    with frames_csv.open(newline='', encoding='utf-8') as stream:
        rows = csv.DictReader(stream)
        if 'frame_end_epoch_ms' not in (rows.fieldnames or []):
            return None
        frames = sorted(((float(row['frametime_ms']), float(row['frame_end_epoch_ms'])) for row in rows), reverse=True)
    pauses = []
    for e in events:
        if e['type'] == 'jdk.GCPhasePause':
            start = datetime.fromisoformat(e['values']['startTime']).timestamp() * 1000
            pauses.append((start, start + 1000 * seconds(e['values']['duration'])))
    pauses.sort()
    starts = [start for start, _ in pauses]
    tail = frames[:math.ceil(len(frames) * 0.01)]
    overlaps = []
    for duration, frame_end in tail:
        frame_start = frame_end - duration
        stop = bisect_left(starts, frame_end)
        overlaps.append(sum(max(0.0, min(frame_end, end) - max(frame_start, start))
                            for start, end in pauses[:stop] if end > frame_start))
    return {'slowest_frames': len(tail), 'frames_overlapping_gc': sum(pause > 0 for pause in overlaps),
            'overlap_ms': sum(overlaps)}


def gc_adjusted_frames(events, frames_csv):
    with frames_csv.open(newline='', encoding='utf-8') as stream:
        rows = csv.DictReader(stream)
        if 'frame_end_epoch_ms' not in (rows.fieldnames or []):
            return None
        frames = [(float(row['frametime_ms']), float(row['frame_end_epoch_ms'])) for row in rows]
    if not frames:
        return None
    pauses = []
    for e in events:
        if e['type'] == 'jdk.GCPhasePause':
            start = datetime.fromisoformat(e['values']['startTime']).timestamp() * 1000
            pauses.append((start, start + 1000 * seconds(e['values']['duration'])))
    pauses.sort()
    starts = [start for start, _ in pauses]
    non_gc = []
    minus_pause = []
    overlap_frames = 0
    overlap_total_ms = 0.0
    for duration, frame_end in frames:
        frame_start = frame_end - duration
        stop = bisect_left(starts, frame_end)
        ov = sum(max(0.0, min(frame_end, end) - max(frame_start, start))
                 for start, end in pauses[:stop] if end > frame_start)
        if ov > 0:
            overlap_frames += 1
            overlap_total_ms += ov
        else:
            non_gc.append(duration)
        minus_pause.append(max(0.001, duration - ov))

    def one_pct_low(values):
        if not values:
            return None
        ordered = sorted(values, reverse=True)
        k = max(1, math.ceil(len(ordered) * 0.01))
        return 1000.0 / (sum(ordered[:k]) / k)

    return {
        'total_frames': len(frames),
        'gc_overlapping_frames': overlap_frames,
        'gc_overlap_total_ms': overlap_total_ms,
        'raw_one_percent_low_fps': one_pct_low([ft for ft, _ in frames]),
        'gc_excluded_one_percent_low_fps': one_pct_low(non_gc),
        'gc_minus_pause_one_percent_low_fps': one_pct_low(minus_pause),
    }


def analyze_alternation(run_dir, events=None):
    frames_csv = run_dir / 'frames.csv'
    with frames_csv.open(newline='', encoding='utf-8') as stream:
        reader = csv.DictReader(stream)
        fields = reader.fieldnames or []
        if 'block_id' not in fields or 'tick_mask' not in fields:
            return None
        rows = list(reader)
    if not rows:
        return None
    profile_rows = None
    profile_path = run_dir / 'profile.csv'
    if profile_path.is_file():
        with profile_path.open(newline='', encoding='utf-8') as stream:
            p_rows = [{k: int(v) for k, v in r.items()} for r in csv.DictReader(stream)]
        if len(p_rows) == len(rows):
            profile_rows = p_rows
    pauses = []
    if events:
        for e in events:
            if e['type'] == 'jdk.GCPhasePause':
                start = datetime.fromisoformat(e['values']['startTime']).timestamp() * 1000
                pauses.append((start, start + 1000 * seconds(e['values']['duration'])))
        pauses.sort()
    starts = [s for s, _ in pauses]

    by_block = defaultdict(list)
    by_mask = defaultdict(list)
    mask_tick_frames = defaultdict(list)
    mask_nontick_frames = defaultdict(list)
    mask_gc_overlaps = Counter()
    for idx, r in enumerate(rows):
        if int(r.get('transition', 0)) != 0:
            continue
        ft = float(r['frametime_ms'])
        bid = int(r['block_id'])
        mask = r['tick_mask']
        by_block[(bid, mask)].append(ft)
        by_mask[mask].append(ft)
        if pauses and 'frame_end_epoch_ms' in r:
            end_ms = float(r['frame_end_epoch_ms'])
            start_ms = end_ms - ft
            stop = bisect_left(starts, end_ms)
            if any(end > start_ms for start, end in pauses[:stop]):
                mask_gc_overlaps[mask] += 1
        if profile_rows is not None:
            if profile_rows[idx].get('TICK_calls', 0) > 0:
                mask_tick_frames[mask].append(ft)
            else:
                mask_nontick_frames[mask].append(ft)

    masks_out = {}
    for mask, fts in by_mask.items():
        s = summarize(fts, 'frame')
        t_fts = mask_tick_frames.get(mask)
        nt_fts = mask_nontick_frames.get(mask)
        masks_out[mask] = {
            'frames': len(fts),
            'mean_ms': s['mean_ms'],
            'fps': s['fps'],
            'one_percent_low_fps': s['one_percent_low_fps'],
            'p95_ms': s['p95_ms'],
            'p99_ms': s['p99_ms'],
            'tick_frames': len(t_fts) if t_fts else 0,
            'with_tick_ms': statistics.mean(t_fts) if t_fts else None,
            'without_tick_ms': statistics.mean(nt_fts) if nt_fts else None,
            'gc_overlapping_frames': mask_gc_overlaps.get(mask, 0),
        }
    blocks_out = [
        {'block_id': bid, 'tick_mask': mask, 'frames': len(fts), 'mean_ms': statistics.mean(fts)}
        for (bid, mask), fts in sorted(by_block.items())
    ]
    return {'masks': masks_out, 'blocks': blocks_out}


def leaf_profiles(selected):
    threads = defaultdict(Counter)
    for event in selected:
        kind = event['type']
        if kind not in ('jdk.ExecutionSample', 'jdk.ObjectAllocationSample'):
            continue
        values = event['values']
        stack = (values.get('stackTrace') or {}).get('frames', [])
        thread = (values.get('sampledThread' if kind == 'jdk.ExecutionSample' else 'eventThread') or {}).get('javaName')
        if stack and thread in ('main', 'Render thread', 'Server thread'):
            if thread == 'main': thread = 'Render thread'
            method = stack[0]['method']
            threads[(thread, kind)][method['type']['name'].replace('/', '.') + '.' + method['name']] += values.get('weight', 1)
    return {f'{thread} {kind}': dict(counts.most_common(12)) for (thread, kind), counts in threads.items()}


def phase_summary(events, start, end, hotspots=False):
    selected = [e for e in events if start <= datetime.fromisoformat(e['values']['startTime']) < end]
    ticks = [seconds(e['values']['averageTickDuration']) * 1000 for e in selected if e['type'] == 'minecraft.ServerTickTime']
    ticks = [v for v in ticks if v > 0]
    durations = [1000 * seconds(e['values']['duration']) for e in selected if e['type'] == 'awake.ServerTick'
                 and datetime.fromisoformat(e['values']['startTime']) + timedelta(seconds=seconds(e['values']['duration'])) <= end]
    individual = summarize(durations, 'tick') if durations else None
    if individual: individual.pop('tps')
    allocations = [e['values']['weight'] for e in selected if e['type'] == 'jdk.ObjectAllocationSample']
    gc = [e['values'] for e in selected if e['type'] == 'jdk.GarbageCollection']
    g1_types = {e['values']['gcId']: e['values']['type'] for e in selected if e['type'] == 'jdk.G1GarbageCollection' and 'gcId' in e['values']}
    gc_counts_by_type = Counter()
    gc_pauses = []
    gc_concurrent_starts = 0
    gc_mixed_count = 0
    gc_old_pauses = 0
    for item in gc:
        gc_id = item.get('gcId')
        g1_type = g1_types.get(gc_id)
        name = item.get('name', 'Unknown')
        label = f'{name}:{g1_type}' if g1_type else name
        gc_counts_by_type[label] += 1
        pause_ms = seconds(item['sumOfPauses']) * 1000
        gc_pauses.append(pause_ms)
        if g1_type == 'Concurrent Start':
            gc_concurrent_starts += 1
        if g1_type in ('Prepare Mixed', 'Mixed'):
            gc_mixed_count += 1
        if name == 'G1Old' or 'Old' in name:
            gc_old_pauses += 1
    gc_regime = 'concurrent' if (gc_concurrent_starts or gc_mixed_count or gc_old_pauses) else 'young-only'
    cpu = [e['values'] for e in selected if e['type'] == 'jdk.CPULoad']
    compilation = [e['values']['duration'] for e in selected if e['type'] == 'jdk.Compilation']
    heap_events = [e['values'] for e in selected if e['type'] == 'jdk.GCHeapSummary']
    heap = [e['heapUsed'] for e in heap_events]
    heap_before = [e['heapUsed'] for e in heap_events if e.get('when') == 'Before GC']
    heap_after = [e['heapUsed'] for e in heap_events if e.get('when') == 'After GC']
    tick_stats = summarize(ticks, 'tick') if ticks else None
    if tick_stats: tick_stats.pop('tps')
    duration = (end - start).total_seconds()
    if duration <= 0: raise ValueError('Invalid JFR sample window')
    packet_bytes = {}
    for direction in ('Sent', 'Received'):
        sizes = [e['values']['bytes'] for e in selected
                 if e['type'] == 'minecraft.Packet' + direction and 'bytes' in e['values']]
        packet_bytes[direction.lower()] = sum(sizes) if sizes else None
    return {'seconds': duration, 'rolling_tick_ms': tick_stats, 'individual_tick_ms': individual, 'allocation_sample_count': len(allocations),
            'estimated_allocated_bytes': sum(allocations) if allocations else None,
            'estimated_allocation_bytes_per_second': sum(allocations) / duration if allocations else None,
            'gc_count': len(gc), 'gc_pause_ms': sum(gc_pauses),
            'gc_max_pause_ms': max(gc_pauses, default=0.0),
            'gc_regime': gc_regime,
            'gc_counts_by_type': dict(gc_counts_by_type),
            'gc_concurrent_starts': gc_concurrent_starts,
            'gc_mixed_count': gc_mixed_count,
            'gc_old_pauses': gc_old_pauses,
            'gc_heap_before_mean_bytes': statistics.mean(heap_before) if heap_before else None,
            'gc_heap_after_mean_bytes': statistics.mean(heap_after) if heap_after else None,
            'gc_heap_after_min_bytes': min(heap_after, default=None),
            'gc_heap_after_max_bytes': max(heap_after, default=None),
            'mean_jvm_cpu_pct': 100 * statistics.mean(e['jvmUser'] + e['jvmSystem'] for e in cpu) if cpu else None,
            'mean_machine_cpu_pct': 100 * statistics.mean(e['machineTotal'] for e in cpu) if cpu else None,
            'compilation_count': len(compilation),
            'recorded_compilation_ms': sum(seconds(value) * 1000 for value in compilation),
            'peak_observed_heap_bytes': max(heap, default=None),
            'recorded_packet_bytes': packet_bytes, 'render_work': render_work(selected, start),
            **({'leaf_profiles': leaf_profiles(selected)} if hotspots else {})}


def marker_times(console, pattern, date):
    markers = {}
    for line in console.read_text(encoding='utf-8').splitlines():
        match = re.search(pattern, line)
        if match:
            moment = datetime.fromisoformat(f'{date}T{match[1]}').astimezone()
            if markers and moment < list(markers.values())[-1]:
                moment += timedelta(days=1)
            markers[match[2]] = moment
    return markers


def report(run_dir, jfr=JFR, hotspots=False):
    client_result = run_dir / 'result.json'
    if client_result.is_file():
        result = json.loads(client_result.read_text(encoding='utf-8'))
        start = datetime.fromtimestamp(result['sampleStartEpochMs'] / 1000, tz=timezone.utc)
        end = datetime.fromtimestamp(result['sampleEndEpochMs'] / 1000, tz=timezone.utc)
        events = read_events(run_dir / 'recording.jfr', jfr, hotspots)
        sample = phase_summary(events, start, end, hotspots)
        sample['tail_gc_overlap'] = tail_gc_overlap(events, run_dir / 'frames.csv')
        sample['gc_adjusted_1pct_low'] = gc_adjusted_frames(events, run_dir / 'frames.csv')
        alternation = analyze_alternation(run_dir, events)
        if alternation is not None:
            sample['tick_alternation'] = alternation
        if (run_dir / 'profile.csv').is_file():
            sample['frame_profile'] = frame_profile(run_dir)
        result = {'phases': {'client_sample': sample}}
        releases = [e['values'] for e in events if e['type'] == 'awake.ComputeOutputRelease']
        if releases:
            result['compute_output_release'] = {
                'observed': len(releases),
                'released': sum(e['liveBefore'] and not e['liveAfter'] for e in releases),
                'still_live': sum(e['liveAfter'] for e in releases),
                'after_sample': sum(datetime.fromisoformat(e['startTime']) >= end for e in releases),
            }
        return result

    metadata = json.loads((run_dir / 'metadata.json').read_text(encoding='utf-8'))
    if 'identities' in metadata:
        server = run_dir / 'server'
        recordings = sorted((server / 'debug').glob('server-*.jfr'))
        if len(recordings) != 1:
            raise ValueError('Expected one Minecraft JFR combat recording')
        recording = recordings[0]
        date = datetime.fromisoformat(recording.name[7:17]).date()
        marks = marker_times(server / 'console.log', r'^\[(\d\d:\d\d:\d\d)\].*AWAKE_MULTIPLAYER_(START|END)$', date)
        if set(marks) != {'START', 'END'}:
            raise ValueError('Missing dedicated multiplayer phase markers')
        events = read_events(recording, jfr, hotspots)
        return {'phases': {'connected_combat': phase_summary(events, marks['START'], marks['END'], hotspots)}}

    date = datetime.fromisoformat(metadata['utc_start']).astimezone().date()
    markers = marker_times(run_dir / 'console.log', r'^\[(\d\d:\d\d:\d\d)\].*BENCHMARK (idle start|crowd start|complete)', date)
    if len(markers) != 3: raise ValueError('Missing benchmark phase markers in console log')
    events = read_events(run_dir / 'recording.jfr', jfr, hotspots)
    output = {'startup_seconds': metadata.get('startup_seconds'), 'phases': {}}
    phases = {'idle': (markers['idle start'], markers['crowd start']),
              'crowd_after_10s_settle': (markers['crowd start'] + timedelta(seconds=10), markers['complete'])}
    for name, (start, end) in phases.items():
        output['phases'][name] = phase_summary(events, start, end, hotspots)
    return output


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('run_dir', type=Path)
    p.add_argument('--jfr', type=Path, default=JFR, help='Path to the Java 17 jfr executable')
    p.add_argument('--hotspots', action='store_true', help='Show the top render and server thread leaf methods')
    args = p.parse_args()
    print(json.dumps(report(args.run_dir, args.jfr, args.hotspots), indent=2))

if __name__ == '__main__': main()
