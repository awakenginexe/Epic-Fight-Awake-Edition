"""Validate matched controlled Windows stock (B), no-EF (A), and Awake (F) trials."""
import argparse
import json
from pathlib import Path

import jfr_report
import power


def power_key(history, start, end):
    samples = history['samples']
    if (history.get('error') or not history.get('after') or not history.get('end') or not history.get('before')
            or power.violation(history['before'], history['after'])
            or not samples or not samples[0]['epoch_ms'] <= start < end <= samples[-1]['epoch_ms']
            or any(e['source'] for e in history['supply'])):
        raise ValueError('Incomplete or interrupted power history')
    first = samples[0]
    if history['before']['plan'] != first['plan'] or history['end'] != samples[-1]:
        raise ValueError('Power history does not match endpoints')
    for sample in samples:
        error = power.violation(first, sample)
        if error:
            raise ValueError(error)
    events = history['effective']
    error = power.effective_error(e['mode'] for e in events)
    if error:
        raise ValueError(error)
    if not first['selected_ac'] or not events or events[0]['epoch_ms'] > start:
        raise ValueError('Cannot establish selected and effective power modes')
    initial = [e['mode'] for e in events if e['epoch_ms'] <= start][-1]
    modes = {initial} | {e['mode'] for e in events if start < e['epoch_ms'] < end}
    return first['plan'], first['selected_ac'], first['selected_dc'], sorted(modes)


def row(root, allow_no_ef=False):
    entry, = json.loads((root / 'comparison.json').read_text(encoding='utf-8'))
    variant = entry['variant']
    allowed = ('A', 'B', 'F') if allow_no_ef else ('B', 'F')
    if variant not in allowed:
        raise ValueError(f'Unsupported comparison variant {variant}')
    run = root / entry['scenario'] / variant
    meta = json.loads((run / 'metadata.json').read_text(encoding='utf-8'))
    probe = entry['probe']
    if (meta['variant'] != variant or not meta['controlled'] or meta.get('error') or probe['status'] != 'ok'
            or any(meta.get(key) != 0 for key in ('exit_code', 'sampler_exit_code', 'power_exit_code'))
            or not entry['process'] or not entry['process']['samples'] or not entry['hardware_gl']):
        raise ValueError(f'{root} failed validation')
    history = json.loads((run / 'power.json').read_text())
    settings = {k: meta[k] for k in (
        'scenario', 'pack_sha256', 'java', 'forge_root', 'width', 'height', 'heap_min', 'heap_max',
        'warmup_seconds', 'sample_seconds', 'entities', 'seed', 'crowd_start', 'closeup', 'armor_trims',
        'player_weapon', 'player_locomotion', 'awake_profile', 'awake_options', 'diagnostics_requested',
        'compute_requested', 'jfr', 'inventory_check', 'reload', 'choose_human', 'platform', 'logical_cpus')}
    settings['power'] = power_key(history, probe['sampleStartEpochMs'], probe['sampleEndEpochMs'])
    settings['musicbox'] = meta.get('musicbox_sha256')
    settings['frame_profile'] = meta.get('frame_profile', False)
    if settings['frame_profile'] != (run / 'profile.csv').is_file():
        raise ValueError(f'Frame profiling request and capture disagree in {root}')
    settings['gl'] = [probe[k] for k in ('gl_vendor', 'gl_renderer', 'gl_version', 'gl_capabilities')]
    settings['mods'] = meta['mod_sha256'].copy()
    if variant == 'A':
        jar = None
        artifact = None
    elif variant == 'B':
        jar = Path(meta['input_paths']['official']).name
        artifact = settings['mods'][jar]  # Epic Fight must match in every row.
    else:
        jar = Path(meta['input_paths']['next_candidate']).name
        artifact = settings['mods'].pop(jar)
    return settings, dict(official_jar=Path(meta['input_paths']['official']).name, run=root.name, run_dir=str(run), variant=variant, jar=jar, sha256=artifact,
                          profile=meta['awake_profile'], **entry['frames'], process=entry['process'])


def gc_info(run_dir):
    if not (run_dir / 'recording.jfr').is_file():
        return None
    rep = jfr_report.report(run_dir)
    sample = rep['phases']['client_sample']
    return {
        'gc_regime': sample['gc_regime'],
        'gc_count': sample['gc_count'],
        'gc_pause_ms': sample['gc_pause_ms'],
        'gc_max_pause_ms': sample['gc_max_pause_ms'],
        'gc_concurrent_starts': sample['gc_concurrent_starts'],
        'gc_mixed_count': sample['gc_mixed_count'],
        'gc_counts_by_type': sample['gc_counts_by_type'],
        'gc_adjusted_1pct_low': sample.get('gc_adjusted_1pct_low'),
    }


def compare(roots, *, stock_high=False, profiles=False, allow_no_ef=False, include_jfr=False):
    rows = []
    official_hash = candidate_hash = None
    for root in roots:
        settings, result = row(root, allow_no_ef=allow_no_ef)
        if allow_no_ef:
            profile = settings.pop('awake_profile')
            variant = result['variant']
            expected = 'High' if variant == 'F' else None
            if profile != expected or settings['awake_options'].pop('profile', profile) != profile:
                raise ValueError(f'Unexpected profile in {root}')
            if variant != 'A':
                stock = settings['mods'].pop(result['official_jar'])
                if official_hash is not None and stock != official_hash:
                    raise ValueError(f'Epic Fight artifact differs in {root}')
                official_hash = stock
            if variant == 'F':
                if candidate_hash is not None and candidate_hash != result['sha256']:
                    raise ValueError(f'Candidate artifact differs in {root}')
                candidate_hash = result['sha256']
        elif stock_high or profiles:
            profile = settings.pop('awake_profile')
            allowed = ('High', 'Low-end', 'Maximum Performance') if profiles else (None, 'High')
            if profile not in allowed or settings['awake_options'].pop('profile', profile) != profile:
                raise ValueError(f'Unexpected profile in {root}')
            if profiles:
                settings['awake_sha256'] = result['sha256']
        if rows:
            changed = [k for k in reference if reference[k] != settings[k]]
            if changed:
                raise ValueError(f'{root} differs in {changed}')
        else:
            reference = settings
        if include_jfr:
            result['gc'] = gc_info(Path(result['run_dir']))
        rows.append(result)
    return rows


def recovery_metrics(a_rows, b_rows, candidate_rows):
    if not a_rows or not b_rows or not candidate_rows:
        raise ValueError('Recovery requires A (no-EF), B (stock EF), and candidate rows')
    fps_a = sum(r['fps'] for r in a_rows) / len(a_rows)
    fps_b = sum(r['fps'] for r in b_rows) / len(b_rows)
    fps_x = sum(r['fps'] for r in candidate_rows) / len(candidate_rows)
    ft_a = sum(r['mean_ms'] for r in a_rows) / len(a_rows)
    ft_b = sum(r['mean_ms'] for r in b_rows) / len(b_rows)
    ft_x = sum(r['mean_ms'] for r in candidate_rows) / len(candidate_rows)
    if fps_a - fps_b <= 0.5 or ft_b - ft_a <= 0.2:
        raise ValueError(f'Invalid recovery denominator: A={fps_a:.3f} FPS, B={fps_b:.3f} FPS')
    regimes = [r.get('gc', {}).get('gc_regime') for r in (*a_rows, *b_rows, *candidate_rows) if r.get('gc')]
    return {
        'fps_a': fps_a,
        'fps_b': fps_b,
        'fps_x': fps_x,
        'mean_ms_a': ft_a,
        'mean_ms_b': ft_b,
        'mean_ms_x': ft_x,
        'fps_recovery_pct': 100.0 * (fps_x - fps_b) / (fps_a - fps_b),
        'frametime_recovery_pct': 100.0 * (ft_b - ft_x) / (ft_b - ft_a),
        'relative_fps_vs_b_pct': 100.0 * (fps_x / fps_b - 1.0),
        'preliminary': len(a_rows) < 2 or len(b_rows) < 2,
        'gc_regime_mismatch': len(set(regimes)) > 1 if regimes else None,
    }


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group()
    group.add_argument('--stock-high', action='store_true', help='Compare stock B and High F')
    group.add_argument('--profiles', action='store_true', help='Compare quality profiles of one Awake build')
    group.add_argument('--ceiling', action='store_true', help='Allow Variant A (no Epic Fight) and compute recovery when A, B, and F are present')
    parser.add_argument('--jfr', action='store_true', help='Include JFR GC regime classification and GC-adjusted 1%% low')
    parser.add_argument('roots', type=Path, nargs='+')
    args = parser.parse_args()
    rows = compare(args.roots, stock_high=args.stock_high, profiles=args.profiles,
                   allow_no_ef=args.ceiling, include_jfr=args.jfr)
    if args.jfr:
        regimes = {r['gc']['gc_regime'] for r in rows if r.get('gc')}
        out = {'rows': rows, 'gc_regime_mismatch': len(regimes) > 1, 'gc_regimes': sorted(regimes)}
        if args.ceiling:
            a = [r for r in rows if r['variant'] == 'A']
            b = [r for r in rows if r['variant'] == 'B']
            f = [r for r in rows if r['variant'] == 'F']
            if a and b and f:
                out['recovery'] = recovery_metrics(a, b, f)
        print(json.dumps(out, indent=2))
    elif args.ceiling:
        a = [r for r in rows if r['variant'] == 'A']
        b = [r for r in rows if r['variant'] == 'B']
        f = [r for r in rows if r['variant'] == 'F']
        out = {'rows': rows}
        if a and b and f:
            out['recovery'] = recovery_metrics(a, b, f)
        print(json.dumps(out, indent=2))
    else:
        print(json.dumps(rows, indent=2))
