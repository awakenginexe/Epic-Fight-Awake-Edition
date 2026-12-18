"""Run isolated offline Forge client comparisons using a production client installation."""
import argparse
import csv
import datetime
import hashlib
import json
import os
from pathlib import Path
import platform
import random
import re
import shutil
import statistics
import subprocess
import sys
import time
import zipfile

import power
import stats

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / '.local/python'))
VERSION = '1.20.1-forge-47.4.28'
JAVA = Path(os.environ['JAVA_HOME']) / 'bin' / ('java.exe' if os.name == 'nt' else 'java') if 'JAVA_HOME' in os.environ else Path(
    r'C:\Program Files\Java\jdk-17\bin\java.exe' if os.name == 'nt' else '/usr/bin/java')
SOFTWARE_RENDERERS = ('llvmpipe', 'softpipe', 'swrast', 'swiftshader', 'gdi generic', 'software rasterizer', 'microsoft basic render')
VALIDATION_FEATURES = {'H': (True, False), 'I': (False, True), 'J': (True, True)}
MUSICBOX = {
    'ffmpeg/ffmpeg.exe': '8a9b0dc724737e1fb3ba9d6dc2e911135bd9e0b9ee61990a7a2a4127ea704fa1',
    'youtubedl/yt-dlp.exe': '4ecf269cf8d492df9a1e5c8b52658a2b531bb18cb7739045229707fa3d8c76b6',
}


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def pack_digest(pack):
    files = {path.relative_to(pack).as_posix(): digest(path) for path in pack.rglob('*') if path.is_file()}
    return hashlib.sha256(json.dumps(files, sort_keys=True, indent=2).encode()).hexdigest()


def stage_musicbox(cache, instance):
    # Music Box 2.0.2 fetches these during mod loading, before the probe can start.
    for name, expected in MUSICBOX.items():
        target = instance / 'musicbox' / name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(cache / name, target)
        if digest(target) != expected:
            raise ValueError(f'Unexpected Music Box dependency: {name}')


def mod_info(path):
    import tomllib
    with zipfile.ZipFile(path) as jar:
        try:
            data = tomllib.loads(jar.read('META-INF/mods.toml').decode('utf-8'))
        except KeyError:
            return set(), set()
    ids = {item['modId'] for item in data.get('mods', [])}
    required = {dep['modId'] for deps in data.get('dependencies', {}).values()
                for dep in deps if dep.get('mandatory', False) and dep.get('side', 'BOTH') != 'SERVER'}
    return ids, required


def copy_settings(source, target):
    for name in ('config', 'resourcepacks', 'shaderpacks', 'defaultconfigs', 'kubejs', 'scripts'):
        folder = source / name
        if folder.is_dir():
            shutil.copytree(folder, target / name)
    if (source / 'options.txt').is_file():
        shutil.copy2(source / 'options.txt', target / 'options.txt')


def snapshot(inputs, pack, probe, official, awake, optimizer, candidate=None, next_candidate=None, validation_candidate=None):
    inputs.mkdir()
    copies = []
    sources = [('probe', probe), ('official', official), ('awake', awake), ('optimizer', optimizer),
               ('candidate', candidate), ('next_candidate', next_candidate), ('validation_candidate', validation_candidate)]
    for label, path in sources:
        if path is None:
            copies.append(None)
            continue
        dest = inputs / label / path.name
        dest.parent.mkdir()
        shutil.copy2(path, dest)
        copies.append(dest)
    if pack:
        dest = inputs / 'pack'
        dest.mkdir()
        copy_settings(pack, dest)
        (dest / 'mods').mkdir()
        for path in sorted((pack / 'mods').glob('*.jar')):
            shutil.copy2(path, dest / 'mods' / path.name)
        pack = dest
    return pack, *copies


def stage(instance, pack, variant, probe, official, awake, optimizer, candidate=None, next_candidate=None,
          validation_candidate=None, diagnostics=None, options=None):
    instance.mkdir(parents=True)
    mods = instance / 'mods'
    mods.mkdir()
    selected = []
    if pack:
        copy_settings(pack, instance)
        available = set() if variant == 'A' else {'epicfight'}
        if variant == 'D':
            available.add('epicfightoptimizer')
        elif variant not in ('A', 'B'):
            available.add('epicfight_awake')
        for jar in sorted((pack / 'mods').glob('*.jar')):
            ids, required = mod_info(jar)
            if ids.intersection({'epicfight', 'epicfight_awake', 'epicfightoptimizer', 'awake_benchmark'}):
                continue
            missing = required.intersection({'epicfight', 'epicfight_awake', 'epicfightoptimizer'} - available)
            if missing:
                raise ValueError(f'Variant {variant} cannot load {jar.name}: requires {sorted(missing)}')
            selected.append(jar)
    selected.append(probe)
    if variant != 'A':
        selected.append(official)
    if variant == 'C':
        selected.append(awake)
    if variant == 'D':
        selected.append(optimizer)
    if variant == 'E':
        selected.append(candidate)
    settings = {}
    if variant in ('F', 'G'):
        selected.append(next_candidate)
        settings['profile'] = 'High' if variant == 'F' else 'Maximum Performance'
    if variant in VALIDATION_FEATURES:
        selected.append(validation_candidate)
        retain, lightweight = VALIDATION_FEATURES[variant]
        settings.update(profile='Maximum Performance', retainedIdleGeometry=str(retain).lower(),
                        distantMobRenderer=str(lightweight).lower())
    if diagnostics is not None and variant not in ('A', 'B', 'D'):
        settings['diagnostics'] = str(diagnostics).lower()
    if options and variant not in ('A', 'B', 'D'):
        settings.update(options)
    if settings:
        set_awake_options(instance, settings)
    hashes = {}
    for jar in selected:
        if jar is None or not jar.is_file() or jar.name in hashes:
            raise ValueError(f'Missing or duplicate mod: {jar}')
        hashes[jar.name] = digest(jar)
        shutil.copy2(jar, mods / jar.name)
    options = instance / 'options.txt'
    lines = options.read_text(encoding='utf-8').splitlines() if options.exists() else []
    lines = [line for line in lines if not line.startswith(('onboardAccessibility:', 'fullscreen:'))]
    options.write_text('\n'.join(lines + ['onboardAccessibility:false', 'fullscreen:false']) + '\n', encoding='utf-8')
    return hashes


def enable_resource_pack(instance, source):
    with zipfile.ZipFile(source) as pack:
        if 'pack.mcmeta' not in pack.namelist():
            raise ValueError('Resource pack needs a root pack.mcmeta')
    target = instance / 'resourcepacks' / source.name
    target.parent.mkdir(exist_ok=True)
    if target.exists():
        raise ValueError('Resource pack name already present in fixture')
    shutil.copy2(source, target)
    options = instance / 'options.txt'
    lines = options.read_text(encoding='utf-8').splitlines()
    selected = next((json.loads(line.partition(':')[2]) for line in lines if line.startswith('resourcePacks:')), [])
    lines = [line for line in lines if not line.startswith('resourcePacks:')]
    lines.append('resourcePacks:' + json.dumps([*selected, 'file/' + target.name]))
    options.write_text('\n'.join(lines) + '\n', encoding='utf-8')


def set_awake_options(instance, settings):
    config = instance / 'config' / 'epicfight_awake.properties'
    config.parent.mkdir(exist_ok=True)
    lines = config.read_text(encoding='utf-8').splitlines() if config.exists() else []
    # The last value wins in java.util.Properties, including previously escaped keys.
    config.write_text('\n'.join(lines + [''] + [f'{key}={value}' for key, value in settings.items()]) + '\n', encoding='utf-8')


def metric(path, column, kind):
    try:
        with path.open(newline='', encoding='utf-8-sig') as f:
            return stats.summarize([float(row[column]) for row in csv.DictReader(f)], kind)
    except (OSError, ValueError, KeyError) as exc:
        return {'unavailable': str(exc)}


def hardware_renderer(name):
    return isinstance(name, str) and bool(name.strip()) and not any(software in name.lower() for software in SOFTWARE_RENDERERS)


def set_graphics_option(instance, key, enabled):
    config = instance / 'config' / 'epicfight-client.toml'
    config.parent.mkdir(exist_ok=True)
    value = f'{key} = {str(enabled).lower()}'
    if config.exists():
        source = config.read_text(encoding='utf-8')
        updated, changes = re.subn(rf'(?m)^([ \t]*){re.escape(key)}[ \t]*=.*$', r'\g<1>' + value, source, count=1)
        if changes == 0:
            updated, groups = re.subn(r'(?m)^\[ingame\][ \t]*$', r'\g<0>\n' + value, source, count=1)
            if groups == 0:
                updated = source + f'\n[ingame]\n{value}\n'
    else:
        updated = f'[ingame]\n{value}\n'
    config.write_text(updated, encoding='utf-8')


def summarize_process(path, probe):
    if not path.is_file():
        return None
    start = probe.get('sampleStartEpochMs', 0)
    end = probe.get('sampleEndEpochMs', 0)
    with path.open(newline='', encoding='utf-8-sig') as source:
        rows = [row for row in csv.DictReader(source) if start <= int(row['epoch_ms']) < end]
    result = {'samples': len(rows)}
    for column in ('cpu_machine_pct', 'working_set_bytes', 'private_commit_bytes',
                   'gpu_busiest_engine_pct', 'gpu_dedicated_bytes', 'host_cpu_pct', 'background_cpu_pct',
                   'cpu_reported_mhz', 'cpu_performance_pct', 'cpu_queue', 'counters_ms', 'filtering_ms', 'nvidia_ms',
                   'pages_input_sec', 'page_reads_sec', 'pagefile_pct',
                   'gpu_core_mhz', 'gpu_memory_mhz', 'gpu_temperature_c', 'gpu_used_mib',
                   'gpu_utilization_pct', 'gpu_power_w', 'available_mb', 'committed_pct'):
        values = [float(row[column]) for row in rows if row.get(column)]
        result[column] = {'mean': statistics.mean(values), 'peak': max(values)} if values else None
        if column == 'available_mb' and values:
            result[column]['min'] = min(values)
    result['gpu_clock_reasons'] = sorted({row['gpu_clock_reasons'] for row in rows if row.get('gpu_clock_reasons')})
    return result


def summarize_window_state(path, probe):
    if not path.is_file() or not probe.get('sampleStartEpochMs'):
        return None
    start, end = probe['sampleStartEpochMs'], probe['sampleEndEpochMs']
    totals = dict(focused_ms=0, iconified_ms=0, screen_open_ms=0, paused_ms=0, observed_ms=0)
    with path.open(newline='', encoding='utf-8') as stream:
        transitions = [(int(row['epoch_ms']), row) for row in csv.DictReader(stream)]
    for i, (timestamp, state) in enumerate(transitions):
        next_timestamp = transitions[i + 1][0] if i + 1 < len(transitions) else end
        duration = max(0, min(end, next_timestamp) - max(start, timestamp))
        totals['observed_ms'] += duration
        for signal in ('focused', 'iconified', 'screen_open', 'paused'):
            if state.get(signal) in ('1', 'true'):
                totals[signal + '_ms'] += duration
    return totals


def sample_window_error(window, duration, controlled):
    if window and any(window[key] for key in ('iconified_ms', 'paused_ms', 'screen_open_ms')):
        return 'The sample window was interrupted by a screen, pause, or minimization'
    if controlled and (not window or window['focused_ms'] != duration or window['observed_ms'] != duration):
        return 'The controlled sample did not have continuous window focus'
    return None


def player_capture_error(run, result, entities, epic, inventory, reload):
    if (result.get('visible_unique_players') != entities or result.get('minimum_player_draws') != entities
            or result.get('maximum_player_draws') != entities or not (run / 'screenshot.png').is_file()):
        return 'The controlled player workload changed or its capture is missing'
    if not epic and (result.get('player_render_check') != 'living_post'
                     or result.get('minimum_body_submissions') != entities):
        return 'Missing completed vanilla player renders'
    if epic and result.get('minimum_body_submissions') != entities:
        return 'Missing Epic Fight body submissions'
    if inventory and not (result.get('inventory_screenshot') and (run / 'inventory.png').is_file()):
        return 'Missing inventory capture'
    if reload and (not result.get('resource_reload_ms') or result.get('post_reload_frames', 0) < 40
                   or not (run / 'post-reload.png').is_file()
                   or result.get('post_reload_bodies') != entities):
        return 'Incomplete post-reload rendering check'
    return None


def round_order(variants, repeat, shuffle_seed=None):
    if shuffle_seed is None:
        return list(variants if repeat % 2 == 0 else reversed(variants))
    order = list(variants)
    random.Random(shuffle_seed + repeat).shuffle(order)
    return order


def trial_timeout(per_trial, suite_deadline):
    if suite_deadline is None:
        return per_trial
    remaining = suite_deadline - time.monotonic()
    if remaining <= 0:
        raise TimeoutError('The suite reached its time limit')
    return min(per_trial, remaining)


def execute(args):
    if not args.stage_only:
        try:
            import minecraft_launcher_lib
        except ImportError as exc:
            raise RuntimeError('Install minecraft-launcher-lib 8.0; see benchmarks/README.md') from exc
    forge = args.forge_root.resolve()
    java = args.java.resolve(strict=True)
    if args.prepare:
        installed = minecraft_launcher_lib.mod_loader.get_mod_loader('forge').install(
            '1.20.1', forge, loader_version='47.4.28', java=java, callback={'setStatus': print})
        print(f'Installed {installed} in {forge}')
        return
    if not args.stage_only and not (forge / 'versions' / VERSION / (VERSION + '.json')).is_file():
        raise ValueError(f'Forge {VERSION} is not installed in {forge}')
    suite_deadline = time.monotonic() + args.suite_timeout if args.suite_timeout else None
    pack = args.pack.resolve(strict=True) if args.pack else None
    probe = args.probe.resolve(strict=True)
    optimizer = args.optimizer.resolve(strict=True) if args.optimizer else None
    root = ROOT / '.local/benchmarks' / ('client-' + datetime.datetime.now().strftime('%Y%m%d-%H%M%S-%f'))
    root.mkdir(parents=True)
    comparison = []
    variants = args.variants
    official = args.official.resolve(strict=True) if set(variants) - {'A'} else None
    awake = args.awake.resolve(strict=True) if 'C' in variants else None
    candidate = args.candidate.resolve(strict=True) if 'E' in variants and args.candidate else None
    next_candidate = args.next_candidate.resolve(strict=True) if set(variants) & {'F', 'G'} and args.next_candidate else None
    validation_candidate = (args.validation_candidate.resolve(strict=True)
                            if set(variants) & VALIDATION_FEATURES.keys() else None)
    if 'E' in variants and not candidate:
        raise ValueError('Variant E requires --candidate')
    if 'D' in variants and not optimizer:
        raise ValueError('Variant D requires --optimizer')
    if set(variants) & {'F', 'G'} and not next_candidate:
        raise ValueError('Variants F and G require --next-candidate')
    sampler = (shutil.which('pwsh') or shutil.which('powershell')) if args.telemetry and os.name == 'nt' and not args.stage_only else None
    if args.telemetry and not sampler and not args.stage_only:
        raise ValueError('Process telemetry needs Windows PowerShell or pwsh')
    source_pack = pack
    pack, probe, official, awake, optimizer, candidate, next_candidate, validation_candidate = snapshot(
        root / 'inputs', pack, probe, official, awake, optimizer, candidate, next_candidate, validation_candidate)
    fingerprint = pack_digest(pack) if pack else None
    # --compute on forces Epic Fight's own flag; off/auto also pin Awake's setting so rows never silently change path.
    awake_options = {} if args.compute == 'on' else {'computeSkinning': args.compute}
    awake_options.update(forceCpu='false', gpuSafety='true', gpuClassOverride='',
                         transformFeedbackSkinning='off')
    awake_options['indexedTranslucentGeometry'] = 'false'
    awake_options.update(item.split('=', 1) for item in args.awake_option)
    for scenario in args.scenario:
        for repeat in range(args.repeats):
            order = round_order(variants, repeat, args.shuffle_seed)
            for position, variant in enumerate(order):
                trial_timeout(args.timeout, suite_deadline)
                run = root / scenario / (f'round-{repeat + 1:02d}' if args.repeats > 1 else '') / variant
                instance = run / 'instance'
                hashes = stage(instance, pack, variant, probe, official, awake, optimizer, candidate, next_candidate,
                               validation_candidate, args.diagnostics,
                               awake_options)
                if args.musicbox_cache:
                    if 'musicbox-forge-2.0.2+1.20.1.jar' not in hashes:
                        raise ValueError('--musicbox-cache requires the Music Box 2.0.2 pack')
                    stage_musicbox(args.musicbox_cache, instance)
                if variant != 'A':
                    set_graphics_option(instance, 'use_compute_shader', args.compute == 'on')
                if scenario in ('players', 'gameplay') and variant != 'A':
                    set_graphics_option(instance, 'enable_player_vanilla_model', False)
                if scenario == 'gameplay':
                    oculus = instance / 'config/oculus.properties'
                    oculus.parent.mkdir(exist_ok=True)
                    with oculus.open('a', encoding='ascii') as f:
                        f.write('\nenableShaders=' + str(args.shader == 'on').lower() + '\n')
                    if args.resource_pack:
                        enable_resource_pack(instance, args.resource_pack)
                (run / 'scenario.properties').write_text(
                    f'scenario={scenario}\nseed=194824\nentities={args.entities}\ncrowdStart={args.crowd_start}\n'
                    f'warmupSeconds={args.warmup}\n'
                    f'sampleSeconds={args.seconds}\ntimeResourceReload={str(args.reload).lower()}\n'
                    f'armorTrims={str(args.armor_trims).lower()}\nplayerWeapon={args.player_weapon}\n'
                    f'playerLocomotion={str(args.player_locomotion).lower()}\ncloseup={str(args.closeup).lower()}\n'
                    f'controlled={str(args.controlled).lower()}\ninventoryCheck={str(args.inventory_check).lower()}\n'
                    f'shader={args.shader}\nchooseHuman={str(args.choose_human).lower()}\n', encoding='utf-8')
                metadata = {'variant': variant, 'shader_request': args.shader,
                            'resource_pack_sha256': digest(args.resource_pack) if args.resource_pack else None, 'scenario': scenario, 'mod_sha256': hashes,
                            'pack': str(source_pack) if source_pack else None, 'pack_sha256': fingerprint,
                            'musicbox_sha256': MUSICBOX if args.musicbox_cache else None,
                            'forge_root': str(forge),
                            'java': str(java), 'repeat': repeat + 1, 'position': position + 1, 'order': order,
                            'shuffle_seed': args.shuffle_seed, 'armor_trims': args.armor_trims,
                            'player_weapon': args.player_weapon,
                            'player_locomotion': args.player_locomotion,
                            'awake_profile': 'Maximum Performance' if variant in VALIDATION_FEATURES else
                                (None if variant in ('A', 'B', 'D') else awake_options.get('profile', {'F': 'High', 'G': 'Maximum Performance'}.get(variant))),
                            'distant_renderer': VALIDATION_FEATURES.get(variant, (None, None))[1],
                            'retained_geometry': VALIDATION_FEATURES.get(variant, (None, None))[0],
                            'diagnostics_requested': args.diagnostics, 'awake_options': awake_options,
                            'frame_profile': args.frame_profile,
                            'tick_alternation': args.tick_alternation,
                            'closeup': args.closeup, 'inventory_check': args.inventory_check, 'reload': args.reload,
                            'choose_human': args.choose_human,
                            'width': args.width, 'height': args.height, 'heap_min': args.heap_min, 'heap_max': args.heap_max,
                            'input_paths': {'probe': str(args.probe), 'official': str(args.official), 'awake': str(args.awake),
                                            'optimizer': str(args.optimizer) if args.optimizer else None,
                                            'candidate': str(args.candidate) if args.candidate else None,
                                            'next_candidate': str(args.next_candidate) if args.next_candidate else None,
                                            'validation_candidate': str(args.validation_candidate) if args.validation_candidate else None},
                            'seed': 194824, 'entities': args.entities, 'crowd_start': args.crowd_start,
                            'warmup_seconds': args.warmup,
                            'sample_seconds': args.seconds, 'suite_timeout_seconds': args.suite_timeout,
                            'jfr': args.jfr, 'compute_requested': args.compute,
                            'controlled': args.controlled, 'client_timeout_seconds': args.timeout,
                            'platform': platform.platform(), 'logical_cpus': os.cpu_count()}
                if args.stage_only:
                    metadata['staged_only'] = True
                    (run / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
                    continue
                metadata['power_scheme_start'] = stats.power_scheme()
                jvm = [f'-Xms{args.heap_min}', f'-Xmx{args.heap_max}', f'-Dawakebench.dir={run}',
                       f'-Dawakebench.ownerPid={os.getpid()}']
                if args.frame_profile:
                    jvm.append('-Dawakebench.frameProfile=true')
                if args.tick_alternation:
                    jvm.append('-Dawakebench.tickAlternation=true')
                    if args.block_seconds is not None:
                        jvm.append(f'-Dawakebench.blockSeconds={args.block_seconds}')
                if args.jfr:
                    jvm.append(f'-XX:StartFlightRecording=filename={run / "recording.jfr"},settings=profile,dumponexit=true')
                opts = {'username': 'Benchmark', 'uuid': '00000000-0000-3000-8000-000000000001',
                        'token': '0', 'executablePath': str(java), 'gameDirectory': str(instance),
                        'jvmArguments': jvm, 'customResolution': True, 'resolutionWidth': str(args.width),
                        'resolutionHeight': str(args.height), 'disableMultiplayer': True,
                        'nativesDirectory': str(forge / 'versions' / VERSION / 'natives')}
                timeout = trial_timeout(args.timeout, suite_deadline)
                # Give the in-game probe time to save partials and stop before the hard limit.
                jvm.append(f'-Dawakebench.stopAt={int((time.time() + timeout - min(15, timeout / 5)) * 1000)}')
                cmd = minecraft_launcher_lib.command.get_minecraft_command(VERSION, str(forge), opts)
                timeout = trial_timeout(args.timeout, suite_deadline)
                print(f'{scenario} {variant}: {run}', flush=True)
                with power.monitor(run, timeout, args.controlled, args.performance, metadata), \
                        (run / 'console.log').open('w', encoding='utf-8') as log:
                    deadline = time.monotonic() + timeout
                    start = datetime.datetime.now(datetime.timezone.utc)
                    metadata['utc_start'] = start.isoformat()
                    proc = subprocess.Popen(cmd, cwd=instance, stdout=log, stderr=subprocess.STDOUT)
                    monitor = None
                    try:
                        metadata['pid'] = proc.pid
                        (run / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
                        if sampler:
                            collector = [sampler, '-NoProfile', '-File', str(ROOT / 'benchmarks/process_metrics.ps1'),
                                         '-GameProcessId', str(proc.pid), '-OutputPath', str(run / 'process.csv'),
                                         '-MaxSeconds', str(max(1, int(timeout)))]
                            if args.controlled:
                                collector.append('-HostTelemetry')
                            monitor = subprocess.Popen(collector, cwd=instance,
                                                       stdout=log, stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW)
                            metadata['sampler_pid'] = monitor.pid
                            (run / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
                        metadata['exit_code'] = proc.wait(timeout=max(0, deadline - time.monotonic()))
                    except subprocess.TimeoutExpired:
                        metadata['error'] = 'timeout'
                    finally:
                        if proc.poll() is None:
                            proc.kill()
                        metadata['exit_code'] = proc.wait()
                        if monitor:
                            try:
                                monitor.wait(timeout=10)
                            except subprocess.TimeoutExpired:
                                monitor.kill()
                                monitor.wait()
                                metadata['error'] = 'sampler timeout'
                            metadata['sampler_exit_code'] = monitor.returncode
                metadata['utc_end'] = datetime.datetime.now(datetime.timezone.utc).isoformat()
                metadata['power_scheme_end'] = stats.power_scheme()
                if 'power' in metadata and any(plan and plan != metadata['power']['before']['plan']
                                               for plan in (metadata['power_scheme_start'], metadata['power_scheme_end'])):
                    metadata['error'] = 'Active plan changed across launch boundaries'
                    power.SUSPENDED.write_text(f"{run}: {metadata['error']}")
                (run / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
                try:
                    result = json.loads((run / 'result.json').read_text(encoding='utf-8'))
                except (OSError, ValueError) as exc:
                    result = {'status': 'error', 'reason': str(exc)}
                gpu_valid = hardware_renderer(result.get('gl_renderer'))
                if result.get('status') == 'ok' and not gpu_valid:
                    result.update(status='error', reason='A hardware OpenGL renderer is required')
                if args.controlled and result.get('status') == 'ok' and (
                        result.get('sample_fps_limit') != 260 or result.get('sample_fps_limit_changed') is not False
                        or result.get('sample_vsync_enabled') is not False or result.get('sample_camera_corrections') != 0):
                    result.update(status='error', reason='Controlled camera, VSync or FPS limit changed')
                if args.choose_human and result.get('status') == 'ok' and result.get('origin_requested') != 'origins:human':
                    result.update(status='error', reason='Probe did not request the Human origin')
                window = summarize_window_state(run / 'window-state.csv', result)
                window_error = sample_window_error(window, args.seconds * 1000, args.controlled)
                if result.get('status') == 'ok' and window_error:
                    result.update(status='error', reason=window_error)
                if args.controlled and result.get('status') == 'ok' and (
                        result.get('framebuffer_width'), result.get('framebuffer_height')) != (args.width, args.height):
                    result.update(status='error', reason='The controlled framebuffer differs from the requested resolution')
                if args.controlled and result.get('status') == 'ok' and scenario == 'players':
                    failure = player_capture_error(run, result, args.entities, variant != 'A', args.inventory_check, args.reload)
                    if failure:
                        result.update(status='error', reason=failure)
                if metadata.get('error') or metadata.get('sampler_exit_code'):
                    result.update(status='error', reason=metadata.get('error', 'Sampler failed'))
                ticks = metric(run / 'ticks.csv', 'tick_ms', 'tick')
                if 'tps' in ticks:
                    ticks.pop('tps')
                    ticks['observed_tps'] = result.get('server_ticks_per_second')
                entry = {'variant': variant, 'scenario': scenario, 'run': str(run), 'probe': result,
                         'exit_code': metadata['exit_code'], 'frames': metric(run / 'frames.csv', 'frametime_ms', 'frame'),
                         'hardware_gl': gpu_valid, 'ticks': ticks,
                         'process': summarize_process(run / 'process.csv', result), 'window': window}
                if result.get('worldReadyEpochMs'):
                    entry['world_ready_seconds'] = result['worldReadyEpochMs'] / 1000 - start.timestamp()
                comparison.append(entry)
                (root / 'comparison.json').write_text(json.dumps(comparison, indent=2), encoding='utf-8')
                if metadata['exit_code'] != 0 or result.get('status') != 'ok':
                    reason = metadata.get('error') or result.get('error') or result.get('reason') or metadata['exit_code']
                    raise RuntimeError(f'Stopped after {scenario} {variant}: {reason}\nPartial results: {root / "comparison.json"}')
    print(f'Staged inputs: {root}' if args.stage_only else f'Comparison: {root / "comparison.json"}')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--forge-root', type=Path, default=ROOT / '.local/forge-client')
    p.add_argument('--java', type=Path, default=JAVA)
    p.add_argument('--prepare', action='store_true', help='Install pinned Forge and base files in the specified isolated Forge root')
    p.add_argument('--stage-only', action='store_true', help='Write inputs and settings without constructing or launching a client command')
    p.add_argument('--pack', type=Path)
    p.add_argument('--musicbox-cache', type=Path, help='Reuse verified Sagi Music Box runtime files from a previous disposable instance/musicbox')
    p.add_argument('--probe', type=Path, default=ROOT / 'benchmarks/harness/build/libs/awake-benchmark-probe.jar')
    p.add_argument('--official', type=Path, default=ROOT / '.local/epic-fight-20.14.17-mc1.20.1-forge.jar')
    p.add_argument('--awake', type=Path, default=ROOT / 'build/libs/epicfight_awake-0.1.0-alpha.jar')
    p.add_argument('--optimizer', type=Path)
    p.add_argument('--candidate', type=Path, help='Awake 0.2 JAR for variant E')
    p.add_argument('--next-candidate', type=Path, help='Awake candidate JAR for the High (F) and Maximum Performance (G) profiles')
    p.add_argument('--validation-candidate', type=Path, help='Awake 0.4 JAR for retained (H), lightweight (I), or both (J)')
    p.add_argument('--variants', nargs='+', choices=[*'ABCDEFG', *VALIDATION_FEATURES], default=['A'])
    p.add_argument('--repeats', type=int, default=1)
    p.add_argument('--shuffle-seed', type=int, help='Randomize each round reproducibly')
    p.add_argument('--width', type=int, default=960)
    p.add_argument('--height', type=int, default=540)
    p.add_argument('--heap-min', default='2G')
    p.add_argument('--heap-max', default='4G')
    p.add_argument('--scenario', action='append', choices=['idle', 'crowd', 'combat', 'mobs', 'mixed', 'players', 'gameplay', 'render-validation'])
    p.add_argument('--shader', choices=['on', 'off'], help='Gameplay only, toggle the staged Oculus selection')
    p.add_argument('--resource-pack', type=Path, help='Gameplay only, enable one additional local ZIP')
    p.add_argument('--warmup', type=int, default=15)
    p.add_argument('--seconds', type=int, default=30)
    p.add_argument('--entities', type=int, default=80)
    p.add_argument('--crowd-start', type=int, default=12, help='Distance in blocks to the first zombie row in the crowd fixture')
    p.add_argument('--timeout', type=int, default=180, help='Hard client time limit in seconds per launch')
    p.add_argument('--suite-timeout', type=int, help='Additional time limit in seconds including staging')
    p.add_argument('--jfr', action='store_true')
    p.add_argument('--awake-option', action='append', default=[], metavar='KEY=VALUE', help='Extra epicfight_awake.properties value for Awake variants')
    p.add_argument('--diagnostics', action='store_true', help='Enable Awake render metrics with JFR')
    p.add_argument('--frame-profile', action='store_true', help='Probe exclusive client times and sample Better Combat callers')
    p.add_argument('--tick-alternation', action='store_true', help='Enable in-process tick fast-path A/B alternation (diagnostics only)')
    p.add_argument('--block-seconds', type=int, help='Seconds per block during --tick-alternation (default 8)')
    p.add_argument('--reload', action='store_true', help='Time one resource-pack reload after the sample window')
    p.add_argument('--armor-trims', action='store_true', help='Trim fixture chestplates or run the focused gameplay trim matrix')
    p.add_argument('--player-weapon', default='minecraft:iron_sword', help='Namespaced held item for the players fixture')
    p.add_argument('--closeup', action='store_true', help='Close cameras for players (16 actors) or combat (4 front-facing attackers)')
    p.add_argument('--player-locomotion', action='store_true', help='Feed Epic Fight strafe state to the moving actors')
    p.add_argument('--telemetry', action='store_true', help='Collect per-process Windows CPU, RAM and WDDM GPU counters')
    p.add_argument('--inventory-check', action='store_true', help='After the sample, open the inventory for 3 s, capture it, close it and report the frame rate over the next 6 s')
    p.add_argument('--controlled', action='store_true', help='Require a focused sample and collect additional host telemetry with --telemetry')
    p.add_argument('--performance', action='store_true', help='Temporarily select Best Performance on AC for a controlled Windows client')
    p.add_argument('--choose-human', action='store_true', help='Confirm the Human origin once in the disposable Sagi world')
    p.add_argument('--compute', choices=['on', 'off', 'auto'], default='off',
                   help='off (default, CPU path; also sets Awake computeSkinning=off), on (Epic Fight compute flag), '
                        'auto (Epic Fight flag off, Awake decides)')
    args = p.parse_args()
    args.scenario = args.scenario or ['idle']
    args.validation_mode = bool(args.validation_candidate or 'render-validation' in args.scenario)
    if args.prepare and args.stage_only:
        p.error('Select either --prepare or --stage-only')
    if args.performance and (not args.controlled or os.name != 'nt'):
        p.error('--performance requires --controlled on Windows')
    if set(args.variants) & VALIDATION_FEATURES.keys() and args.validation_candidate is None:
        p.error('Variants H, I and J require --validation-candidate')
    if args.diagnostics and not args.jfr:
        p.error('--diagnostics requires --jfr')
    if args.frame_profile and not args.jfr:
        p.error('--frame-profile requires --jfr')
    if args.tick_alternation and not (args.diagnostics and args.frame_profile and args.jfr):
        p.error('--tick-alternation requires --diagnostics --frame-profile --jfr')
    if args.block_seconds is not None and not 3 <= args.block_seconds <= 30:
        p.error('--block-seconds must be between 3 and 30')
    if not 0 <= args.warmup <= 300 or not 1 <= args.seconds <= 300 or not 1 <= args.entities <= 500 or not 1 <= args.timeout <= 3600:
        p.error('Use 0-300 seconds of warmup, 1-300 sample seconds, 1-500 entities and 1-3600 seconds of timeout')
    if args.controlled and args.warmup == 0:
        p.error('A controlled sample needs warmup time for its initial capture and workload')
    if 'gameplay' in args.scenario:
        if args.scenario != ['gameplay'] or args.controlled or set(args.variants) - {'B', 'F'} or not args.pack:
            p.error('Gameplay requires --pack and B or F, without a controlled performance sample')
        args.shader = args.shader or 'off'
    elif args.shader or args.resource_pack:
        p.error('Shader and resource pack overrides require gameplay')
    elif args.choose_human and not (args.pack and args.controlled and args.scenario == ['players']):
        p.error('--choose-human requires --pack --controlled --scenario players')
    if not 8 <= args.crowd_start <= 96:
        p.error('Crowd start must be between 8 and 96 blocks')
    if 'render-validation' in args.scenario and not 48 <= args.entities <= 96:
        p.error('Render validation requires 48 to 96 zombies')
    if not 1 <= args.repeats <= 100 or not 320 <= args.width <= 7680 or not 240 <= args.height <= 4320 or not all(re.fullmatch(r'[1-9][0-9]*[mMgG]', value) for value in (args.heap_min, args.heap_max)):
        p.error('Invalid repeats, dimensions, or heap size (use sizes such as 2G)')
    if args.variants and len(args.variants) != len(set(args.variants)):
        p.error('Specify each variant once per run')
    if len(args.scenario) != len(set(args.scenario)):
        p.error('Specify each scenario once per run')
    if args.suite_timeout is not None and not 1 <= args.suite_timeout <= 7200:
        p.error('Suite time limit must be between 1 and 7200 seconds')
    if not args.prepare and not args.stage_only and len(args.variants) * len(args.scenario) * args.repeats > 1:
        p.error('Run one client launch per command. Use --stage-only to prepare multiple inputs.')
    if not re.fullmatch(r'[a-z0-9_.-]+:[a-z0-9_./-]+', args.player_weapon):
        p.error('Use a namespaced player weapon item ID')
    try:
        execute(args)
    except KeyboardInterrupt:
        p.exit(130, 'Benchmark cancelled.\n')
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile) as exc:
        p.exit(1, f'{exc}\n')


if __name__ == '__main__':
    main()
