"""Run a fresh, local-only Forge dedicated server benchmark; no game clients are simulated."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import platform
import queue
import re
import shutil
import subprocess
import threading
import time

import stats

ROOT = Path(__file__).resolve().parents[1]
JAVA = Path(r'C:\Program Files\Java\jdk-17\bin\java.exe') if os.name == 'nt' else Path('/usr/bin/java')
LIBS = ROOT / '.local/server/libraries'
ARGS = ('libraries/net/minecraftforge/forge/1.20.1-47.4.28/' +
        ('win_args.txt' if os.name == 'nt' else 'unix_args.txt'))


def digest(path):
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''): h.update(block)
    return h.hexdigest()


def damaged_targets(console):
    _, marker, result = console.rpartition('BENCHMARK complete')
    match = re.search(r'Test passed, count: (\d+)', result) if marker else None
    return int(match[1]) if match else None


def mob_commands(scenario, count):
    if scenario == 'crowd':
        for i in range(count):
            yield f'summon minecraft:zombie {i % 10} 5 {i // 10} {{PersistenceRequired:1b}}'
        return
    for i in range(count):
        x, z = (i % 12) * 4 - 22, 10 + (i // 12) * 4
        yield (f'summon minecraft:zombie {x} -60 {z} '
               '{NoAI:1b,PersistenceRequired:1b,Tags:["awakebench_attacker"],Rotation:[0.0f,0.0f]}')
        yield (f'summon minecraft:cow {x} -60 {z + 1} '
               '{NoAI:1b,PersistenceRequired:1b,Tags:["awakebench_target"],Health:1024.0f,Attributes:['
               '{Name:"minecraft:generic.max_health",Base:1024.0d},'
               '{Name:"minecraft:generic.knockback_resistance",Base:1.0d}]}')


def sample(seconds, command, tps, combat=False):
    commands = [(i, tps) for i in range(0, seconds * 10, 100)]
    if combat:
        attack = 'epicfight animator play @e[type=minecraft:zombie,tag=awakebench_attacker] epicfight:zombie/attack1'
        commands.extend((i, attack) for i in range(0, seconds * 10 - 10, 12))
    start = time.monotonic()
    for deciseconds, value in sorted(commands):
        time.sleep(max(0, start + deciseconds / 10 - time.monotonic()))
        command(value)
    time.sleep(max(0, start + seconds - time.monotonic()))


def stop_server(proc, deadline):
    if proc.poll() is not None:
        return
    try:
        proc.stdin.write('stop\n')
        proc.stdin.flush()
    except OSError:
        pass
    try:
        proc.wait(timeout=max(0, min(60, deadline - time.monotonic())))
    except subprocess.TimeoutExpired:
        proc.kill()
        proc.wait()


def run(args):
    eula = Path(args.eula).read_text(encoding='utf-8-sig')
    if not any(line.strip().lower().replace(' ', '') == 'eula=true' for line in eula.splitlines()):
        raise ValueError('The supplied EULA file must explicitly contain eula=true')
    root = ROOT / '.local/benchmarks'
    root.mkdir(parents=True, exist_ok=True)
    run_dir = root / (datetime.datetime.now().strftime('%Y%m%d-%H%M%S-%f') + '-' + args.label)
    run_dir.mkdir()
    shutil.copytree(args.libraries, run_dir / 'libraries')
    (run_dir / 'mods').mkdir()
    mods = {}
    for jar in args.mod + ([args.spark] if args.spark else []):
        jar = Path(jar).resolve(strict=True)
        if jar.suffix.lower() != '.jar' or jar.name in mods: raise ValueError('Invalid or duplicate mod jar')
        mods[jar.name] = digest(jar)
        shutil.copy2(jar, run_dir / 'mods' / jar.name)
    (run_dir / 'eula.txt').write_text('eula=true\n', encoding='utf-8')
    (run_dir / 'server.properties').write_text('\n'.join([
        'server-ip=127.0.0.1', f'server-port={args.port}', 'online-mode=true',
        'level-seed=194824', 'level-type=minecraft:flat', 'spawn-protection=0',
        'view-distance=6', 'simulation-distance=6', 'max-players=1',
        'enable-rcon=false', 'enable-query=false', 'enable-jmx-monitoring=false',
        'motd=Isolated benchmark', 'difficulty=normal']) + '\n', encoding='utf-8')
    metadata = {'label': args.label, 'mods_sha256': mods, 'java': str(args.java),
                'platform': platform.platform(), 'processor': platform.processor(),
                'logical_cpus': os.cpu_count(), 'warmup_seconds': args.warmup,
                'scenario_seconds': args.seconds, 'mobs': args.mobs, 'timeout_seconds': args.timeout,
                'seed': 194824, 'port': args.port, 'clients_launched': 0, 'scenario': args.scenario,
                'power_scheme_start': stats.power_scheme(),
                'utc_start': datetime.datetime.now(datetime.timezone.utc).isoformat()}
    (run_dir / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
    cmd = [str(args.java.resolve(strict=True)), '-Xms2G', '-Xmx2G',
           f'-XX:StartFlightRecording=filename={run_dir / "recording.jfr"},settings=profile,dumponexit=true',
           '@' + ARGS, 'nogui']
    output = queue.Queue()
    start = time.monotonic()
    end = start + args.timeout
    proc = subprocess.Popen(cmd, cwd=run_dir, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, text=True, encoding='utf-8', errors='replace', bufsize=1)
    def read_output():
        with (run_dir / 'console.log').open('w', encoding='utf-8') as log:
            for line in proc.stdout:
                log.write(line); log.flush(); output.put(line)
    reader = threading.Thread(target=read_output, daemon=True)
    reader.start()
    def command(value):
        if time.monotonic() >= end - 60:
            metadata['error'] = 'timeout'
            raise TimeoutError('Server reached shutdown reserve')
        proc.stdin.write(value + '\n'); proc.stdin.flush()
    # Bound this child even if progress stalls during a sample or a console write.
    def expire():
        if proc.poll() is None:
            metadata['error'] = 'timeout'
            proc.kill()
    timer = threading.Timer(max(0, end - time.monotonic()), expire)
    timer.start()
    try:
        metadata['pid'] = proc.pid
        (run_dir / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
        print(run_dir, proc.pid, flush=True)
        workload = args.warmup + 2 * args.seconds + 10 + (15 if args.spark else 0)
        deadline = min(start + 300, end - 60 - workload)
        ready = False
        while time.monotonic() < deadline:
            if proc.poll() is not None: raise RuntimeError(f'Server exited {proc.returncode}; see {run_dir / "console.log"}')
            try: line = output.get(timeout=1)
            except queue.Empty: continue
            if 'Done (' in line:
                ready = True; break
        if not ready:
            metadata['error'] = 'startup timeout'
            raise TimeoutError(f'Server did not become ready; see {run_dir / "console.log"}')
        metadata['startup_seconds'] = time.monotonic() - start
        command('gamerule doMobSpawning false')
        command('gamerule doDaylightCycle false')
        command('gamerule doWeatherCycle false')
        command('time set midnight')
        command('forceload add -32 0 31 95' if args.scenario == 'combat' else 'forceload add 0 0')
        time.sleep(args.warmup)
        command('say BENCHMARK idle start')
        tps = 'spark tps' if args.spark else 'forge tps'
        sample(args.seconds, command, tps)
        command('say BENCHMARK crowd start')
        for value in mob_commands(args.scenario, args.mobs):
            command(value)
        time.sleep(10)
        if args.spark:
            command('spark profiler start')
        sample(args.seconds, command, tps, combat=args.scenario == 'combat')
        command('say BENCHMARK complete')
        if args.scenario == 'combat':
            command('execute if entity @e[type=minecraft:cow,tag=awakebench_target,nbt=!{Health:1024.0f}]')
        if args.spark:
            command('spark profiler stop --save-to-file')
            deadline = time.monotonic() + 15
            while time.monotonic() < deadline and proc.poll() is None:
                try: line = output.get(timeout=1)
                except queue.Empty: continue
                if '.sparkprofile' in line:
                    metadata['spark_saved_profile'] = True
                    break
        metadata['completed'] = True
    finally:
        stop_server(proc, end)
        timer.cancel()
        timer.join()
        reader.join(timeout=5)
        metadata['exit_code'] = proc.returncode
        metadata['utc_end'] = datetime.datetime.now(datetime.timezone.utc).isoformat()
        metadata['power_scheme_end'] = stats.power_scheme()
        if proc.returncode or 'error' in metadata:
            metadata['completed'] = False
        metadata['logged_joins'] = (run_dir / 'console.log').read_text(encoding='utf-8').count(' joined the game')
        (run_dir / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
        print(run_dir, flush=True)
    if 'error' in metadata: raise TimeoutError(metadata['error'])
    if proc.returncode: raise RuntimeError(f'Server exit code {proc.returncode}')
    if args.scenario == 'combat':
        count = damaged_targets((run_dir / 'console.log').read_text(encoding='utf-8'))
        metadata.update(damaged_targets=count, completed=count == args.mobs)
        (run_dir / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
        if count != args.mobs:
            raise RuntimeError(f'Expected {args.mobs} damaged targets, observed {count}')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--label', required=True, choices=['A', 'B', 'C', 'D', 'E'])
    p.add_argument('--scenario', choices=['crowd', 'combat'], default='crowd', help='Combat requires Epic Fight')
    p.add_argument('--mod', action='append', default=[])
    p.add_argument('--spark', type=Path, help='Include this Spark JAR and save the profile locally')
    p.add_argument('--java', type=Path, default=JAVA, help='Java 17 executable')
    p.add_argument('--libraries', type=Path, default=LIBS, help='Forge 47.4.28 server libraries directory')
    p.add_argument('--eula', required=True)
    p.add_argument('--port', type=int, default=25595)
    p.add_argument('--warmup', type=int, default=30)
    p.add_argument('--seconds', type=int, default=60)
    p.add_argument('--timeout', type=int, default=540, help='Server lifetime including startup and 60 s for shutdown')
    p.add_argument('--mobs', type=int, default=80)
    args = p.parse_args()
    if args.warmup < 0 or args.seconds < 10 or not 0 <= args.mobs <= 200 or not 1024 <= args.port <= 65535:
        p.error('Require warmup >= 0, seconds >= 10, 0-200 mobs and port 1024-65535')
    if args.scenario == 'combat' and (args.label == 'A' or args.mobs < 1):
        p.error('Use a variant with Epic Fight and at least one pair for dedicated combat')
    if args.warmup + 2 * args.seconds + 10 + (15 if args.spark else 0) + 60 >= args.timeout:
        p.error('Reserve time for startup, warmup, both samples, settling and shutdown')
    run(args)

if __name__ == '__main__': main()
