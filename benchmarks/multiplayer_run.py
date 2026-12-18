"""Run two offline Forge clients against a disposable loopback dedicated server."""
import argparse
import datetime
import json
import os
import queue
import re
import shutil
import subprocess
import threading
import time
import uuid
from pathlib import Path

import client_run as client
import server_run as server


def wait_for(predicate, processes, timeout, description):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if predicate():
            return
        for process in processes:
            if process.poll() is not None:
                raise RuntimeError(f'{description}: process exited {process.returncode}')
        time.sleep(0.25)
    raise TimeoutError(f'Timed out waiting for {description}')


def run(args):
    import minecraft_launcher_lib

    eula = args.eula.read_text(encoding='utf-8-sig')
    if not any(line.strip().lower().replace(' ', '') == 'eula=true' for line in eula.splitlines()):
        raise ValueError('The supplied EULA file must explicitly contain eula=true')
    java = args.java.resolve(strict=True)
    forge = args.forge_root.resolve(strict=True)
    official = args.official.resolve(strict=True)
    probe = args.probe.resolve(strict=True)
    candidate = args.candidate.resolve(strict=True) if args.candidate else None
    if not (forge / 'versions' / client.VERSION / (client.VERSION + '.json')).is_file():
        raise ValueError('Pinned Forge client installation missing')
    root = server.ROOT / '.local/benchmarks' / ('multiplayer-' + datetime.datetime.now().strftime('%Y%m%d-%H%M%S-%f'))
    root.mkdir(parents=True)
    dedicated = root / 'server'
    dedicated.mkdir()
    shutil.copytree(args.libraries, dedicated / 'libraries')
    (dedicated / 'mods').mkdir()
    selected = [official] + ([candidate] if candidate else []) + [jar.resolve(strict=True) for jar in args.addon]
    if len({jar.name for jar in selected}) != len(selected):
        raise ValueError('Duplicate local mod filenames')
    for jar in selected:
        shutil.copy2(jar, dedicated / 'mods' / jar.name)
    (dedicated / 'eula.txt').write_text('eula=true\n', encoding='utf-8')
    (dedicated / 'server.properties').write_text('\n'.join([
        'server-ip=127.0.0.1', f'server-port={args.port}', 'online-mode=false',
        'level-seed=194824', 'level-type=minecraft:flat', 'spawn-protection=0',
        'view-distance=6', 'simulation-distance=6', 'max-players=2', 'pvp=true',
        'enable-rcon=false', 'enable-query=false', 'enable-jmx-monitoring=false',
        'motd=Isolated benchmark', 'difficulty=normal']) + '\n', encoding='utf-8')
    metadata = {'mods_sha256': {p.name: server.digest(p) for p in selected + [probe]},
                'identities': ['BenchOne', 'BenchTwo'], 'port': args.port,
                'seconds': args.seconds, 'weapon': args.weapon,
                'opponents': 'players' if args.duel else 'cows', 'status': 'running'}
    processes, logs = [], []
    reader = None
    output = queue.Queue()
    try:
        server_log = (dedicated / 'console.log').open('w', encoding='utf-8')
        logs.append(server_log)
        cmd = [str(java), '-Xms1G', '-Xmx2G',
               f'-XX:StartFlightRecording=filename={dedicated / "recording.jfr"},settings=profile,dumponexit=true',
               '@' + server.ARGS, 'nogui']
        srv = subprocess.Popen(cmd, cwd=dedicated, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, text=True, encoding='utf-8', errors='replace', bufsize=1)
        processes.append(srv)
        def read_server():
            for line in srv.stdout:
                server_log.write(line)
                server_log.flush()
                output.put(line)
        reader = threading.Thread(target=read_server, daemon=True)
        reader.start()
        def ready():
            while not output.empty():
                if 'Done (' in output.get_nowait():
                    return True
            return False
        wait_for(ready, processes, args.timeout, 'server startup')
        def command(value):
            srv.stdin.write(value + '\n')
            srv.stdin.flush()
        for name in metadata['identities']:
            run_dir = root / name
            instance = run_dir / 'instance'
            client.stage(instance, None, 'E' if candidate else 'B', probe, official, None, None, candidate)
            for jar in args.addon:
                shutil.copy2(jar, instance / 'mods' / jar.name)
            opts = {'username': name, 'uuid': str(uuid.uuid3(uuid.NAMESPACE_DNS, 'OfflinePlayer:' + name)),
                    'token': '0', 'executablePath': str(java), 'gameDirectory': str(instance),
                    'jvmArguments': ['-Xms1G', '-Xmx2G', f'-Dawakebench.dir={run_dir}',
                                     f'-Dawakebench.ownerPid={os.getpid()}',
                                     f'-Dawakebench.multiplayer={root}', f'-Dawakebench.multiplayer.port={args.port}',
                                     f'-Dawakebench.multiplayer.seconds={args.seconds}'],
                    'customResolution': True, 'resolutionWidth': '640', 'resolutionHeight': '360',
                    'nativesDirectory': str(forge / 'versions' / client.VERSION / 'natives')}
            cmd = minecraft_launcher_lib.command.get_minecraft_command(client.VERSION, str(forge), opts)
            client_log = (run_dir / 'console.log').open('w', encoding='utf-8')
            logs.append(client_log)
            processes.append(subprocess.Popen(cmd, cwd=instance, stdout=client_log, stderr=subprocess.STDOUT))
            # Let Forge finish each login handshake before opening the next connection.
            wait_for(lambda: (run_dir / 'joined').exists(), processes, args.timeout, f'{name} joining')
        for value in ['gamerule doMobSpawning false', 'gamerule doDaylightCycle false', 'gamerule doMobLoot false',
                      'gamerule naturalRegeneration false', 'scoreboard objectives add awake_hp dummy',
                      'gamemode survival @a', f'item replace entity @a weapon.mainhand with {args.weapon}',
                      'epicfight mode epicfight @a', 'tp BenchOne 0.5 -60 0.5 0 0']:
            command(value)
        if args.duel:
            command('tp BenchTwo 0.5 -60 2.5 180 0')
            for name in metadata['identities']:
                command(f'attribute {name} minecraft:generic.max_health base set 1024')
                command(f'attribute {name} minecraft:generic.knockback_resistance base set 1')
                command(f'effect give {name} minecraft:instant_health 1 8 true')
            selectors = {name: name for name in metadata['identities']}
        else:
            command('tp BenchTwo 8.5 -60 0.5 0 0')
            command(target_command('TargetOne', 0.5))
            command(target_command('TargetTwo', 8.5))
            selectors = {name: f'@e[tag={name},limit=1]' for name in ('TargetOne', 'TargetTwo')}
        command('say AWAKE_MULTIPLAYER_READY')
        time.sleep(args.warmup)
        initial_health = target_health(command, output, processes, selectors)
        command('jfr start')
        command('say AWAKE_MULTIPLAYER_START')
        (root / 'start').touch()
        wait_for(lambda: all((root / name / 'completed').exists() for name in metadata['identities']),
                 processes, args.seconds + 60, 'both clients completing')
        time.sleep(1)
        health = target_health(command, output, processes, selectors)
        (root / 'stop').touch()
        command('say AWAKE_MULTIPLAYER_END')
        command('jfr stop')
        metadata['attacks_requested'] = {name: int((root / name / 'completed').read_text()) for name in metadata['identities']}
        metadata['initial_health'] = initial_health
        metadata['target_health'] = health
        if not all(0 < health[name] < initial_health[name] for name in selectors) or not all(metadata['attacks_requested'].values()):
            raise RuntimeError(f'Connected combat failed to damage both targets: {initial_health} → {health}')
        metadata['status'] = 'ok'
    except Exception as error:
        metadata['error'] = str(error)
        raise
    finally:
        if metadata['status'] == 'running': metadata['status'] = 'error'
        if processes and processes[0].poll() is None:
            try:
                processes[0].stdin.write('stop\n'); processes[0].stdin.flush()
                processes[0].wait(timeout=60)
            except (BrokenPipeError, subprocess.TimeoutExpired):
                processes[0].kill()
        for proc in processes:
            if proc.poll() is None:
                proc.kill()
            proc.wait()
        if reader:
            reader.join(timeout=5)
        for log in logs:
            log.close()
        (root / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
        print(root, flush=True)


def target_health(command, output, processes, selectors):
    for name, selector in selectors.items():
        command(f'scoreboard players reset {name} awake_hp')
        command(f'execute store result score {name} awake_hp run data get entity {selector} Health 10')
        command(f'scoreboard players get {name} awake_hp')
    health = {}

    def results():
        while not output.empty():
            score = re.search(r'(\w+) has (-?\d+) \[awake_hp\]', output.get_nowait())
            if score and score[1] in selectors:
                health[score[1]] = int(score[2]) / 10
        return len(health) == len(selectors)

    wait_for(results, processes, 15, 'target health scores')
    return health


def target_command(name, x):
    return (f'summon minecraft:cow {x} -60 2.5 '
            f'{{Tags:["{name}"],NoAI:1b,PersistenceRequired:1b,Health:1024.0f,Attributes:['
            '{Name:"minecraft:generic.max_health",Base:1024.0d},'
            '{Name:"minecraft:generic.knockback_resistance",Base:1.0d}]}')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--eula', type=Path, required=True)
    p.add_argument('--candidate', type=Path)
    p.add_argument('--addon', action='append', type=Path, default=[], help='Install the same addon on server and clients')
    p.add_argument('--duel', action='store_true', help='Have the two players attack each other')
    p.add_argument('--weapon', default='minecraft:iron_sword')
    p.add_argument('--official', type=Path, default=client.ROOT / '.local/epic-fight-20.14.17-mc1.20.1-forge.jar')
    p.add_argument('--probe', type=Path, default=client.ROOT / 'benchmarks/harness/build/libs/awake-benchmark-probe.jar')
    p.add_argument('--java', type=Path, default=client.JAVA)
    p.add_argument('--forge-root', type=Path, default=client.ROOT / '.local/forge-client')
    p.add_argument('--libraries', type=Path, default=server.LIBS)
    p.add_argument('--port', type=int, default=25595)
    p.add_argument('--warmup', type=int, default=10)
    p.add_argument('--seconds', type=int, default=30)
    p.add_argument('--timeout', type=int, default=300)
    args = p.parse_args()
    if not 1024 <= args.port <= 65535 or not 0 <= args.warmup <= 300 or not 1 <= args.seconds <= 300 or not 1 <= args.timeout <= 600:
        p.error('Invalid port or duration')
    if not re.fullmatch(r'[a-z0-9_.-]+:[a-z0-9_./-]+', args.weapon):
        p.error('Use a namespaced weapon item ID')
    run(args)


if __name__ == '__main__':
    main()
