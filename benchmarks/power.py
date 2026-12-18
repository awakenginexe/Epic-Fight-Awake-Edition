"""Windows controlled-client power guard. Standalone invocation is read-only."""
from contextlib import contextmanager
import ctypes as c
import json
import os
from pathlib import Path
import subprocess
import sys
import threading
import time
import uuid

BEST = 'ded574b5-45a0-4f42-8737-46345c09c238'
MODES = ('saver', 'efficiency', 'balanced', 'high', 'max', 'game', 'mixed-reality')
RECORD = Path.home() / '.awake-benchmark-power.json'
SUSPENDED = RECORD.with_suffix('.suspended')
if os.name == 'nt':
    power = c.WinDLL('powrprof')
    kernel = c.WinDLL('kernel32', use_last_error=True)


def check(name, code):
    if code:
        raise OSError(code, f'{name} failed ({code}): {c.FormatError(code)}')


def selected(source):
    name = 'PowerGetUserConfigured' + source + 'PowerMode'
    if not hasattr(power, name):
        return None
    guid = c.create_string_buffer(16)
    check(name, getattr(power, name)(guid))
    return str(uuid.UUID(bytes_le=guid.raw))


def state():
    status = c.create_string_buffer(12)
    if not kernel.GetSystemPowerStatus(status):
        raise c.WinError(c.get_last_error())
    guid = c.c_void_p()
    check('PowerGetActiveScheme', power.PowerGetActiveScheme(None, c.byref(guid)))
    try:
        plan = str(uuid.UUID(bytes_le=c.string_at(guid, 16)))
    finally:
        kernel.LocalFree(guid)
    ac, flags, level, saver = status.raw[:4]
    return dict(epoch_ms=time.time_ns() // 1000000, plan=plan, selected_ac=selected('AC'),
                selected_dc=selected('DC'), ac=ac, battery_pct=None if level == 255 else level,
                battery_flags=flags, saver=saver)


def configure(value):
    name = 'PowerSetUserConfiguredACPowerMode'
    if not hasattr(power, name):
        raise RuntimeError(name + ' unavailable')
    check(name, getattr(power, name)(uuid.UUID(value).bytes_le))
    if selected('AC') != value:
        raise RuntimeError(name + ' readback mismatch')


def recover(path):
    saved = json.loads(path.read_text())
    current = selected('AC')
    if current is None:
        raise RuntimeError('Cannot check AC ownership')
    if current == saved['applied']:
        configure(saved['original'])
        outcome = 'restored'
    else:
        outcome = 'preserved current AC mode'
    path.unlink()
    return outcome


def violation(initial, now):
    if now['ac'] != 1 or now['saver']:
        return 'AC missing or energy saver active'
    if any(now[k] != initial[k] for k in ('plan', 'selected_ac', 'selected_dc')):
        return 'Power configuration changed'
    return None


def effective_error(modes):
    normal = set(modes) - {'game'}
    if len(normal) > 1 or not normal <= {'balanced', 'high', 'max'}:
        return 'Unexpected effective power mode'
    return None


@contextmanager
def supply_changes(changes):
    if not hasattr(power, 'PowerSettingRegisterNotification'):
        yield
        return

    @c.WINFUNCTYPE(c.c_ulong, c.c_void_p, c.c_ulong, c.c_void_p)
    def changed(context, kind, data):
        # POWERBROADCAST_SETTING contains a GUID, byte count, then the AC/DC DWORD.
        if kind == 0x8013 and data and c.c_uint.from_address(data + 16).value == 4:
            changes.append(dict(epoch_ms=time.time_ns() // 1000000, source=c.c_uint.from_address(data + 20).value))
        return 0

    handle = c.c_void_p()
    recipient = (c.c_void_p * 2)(c.cast(changed, c.c_void_p), None)
    source = uuid.UUID('5d3e9a59-e9d5-4b00-a6bd-ff34ff516548').bytes_le
    check('PowerSettingRegisterNotification', power.PowerSettingRegisterNotification(
        source, 2, recipient, c.byref(handle)))
    try:
        yield
    finally:
        check('PowerSettingUnregisterNotification', power.PowerSettingUnregisterNotification(handle))


@contextmanager
def notifications(events):
    register = getattr(power, 'PowerRegisterForEffectivePowerModeNotifications', None)
    if not register:
        yield
        return

    @c.WINFUNCTYPE(None, c.c_uint, c.c_void_p)
    def changed(mode, context):
        events.append(dict(epoch_ms=time.time_ns() // 1000000,
                           mode=MODES[mode] if mode < len(MODES) else 'unknown'))

    handle = c.c_void_p()
    result = register(2, changed, None, c.byref(handle))
    if result:
        check('PowerRegisterForEffectivePowerModeNotifications', register(1, changed, None, c.byref(handle)))
    try:
        for _ in range(100):
            if events:
                break
            time.sleep(.01)
        if not events:
            raise RuntimeError('No effective mode notification')
        yield
    finally:
        check('PowerUnregisterFromEffectivePowerModeNotifications',
              power.PowerUnregisterFromEffectivePowerModeNotifications(handle))


def watch(run, seconds, performance):
    if RECORD.exists() or SUSPENDED.exists():
        raise RuntimeError(f'Inspect {RECORD} and {SUSPENDED} before continuing')
    events, samples = [], []
    before = state()
    report = dict(before=before, effective=events, samples=samples, supply=[], recovery='unchanged')
    owned = False
    path = run / 'power.json'
    try:
        reason = violation(before, before)
        if reason:
            raise RuntimeError(reason)
        if performance and before['selected_ac'] != BEST:
            if not before['selected_ac']:
                raise RuntimeError('AC mode API unavailable')
            with RECORD.open('x') as f:
                json.dump(dict(original=before['selected_ac'], applied=BEST, pid=os.getpid(), run=str(run)), f)
                f.flush()
                os.fsync(f.fileno())
            owned = True
            configure(BEST)
        expected = dict(before, selected_ac=BEST) if performance else before
        stopped = threading.Event()
        # The pipe closes on runner exit, including cancellation. Also bound orphan lifetime.
        def wait_for_owner():
            sys.stdin.buffer.read(1)
            stopped.set()
        threading.Thread(target=wait_for_owner, daemon=True).start()
        deadline = time.monotonic() + seconds + 20
        with supply_changes(report['supply']), notifications(events):
            while True:
                sample = state()
                samples.append(sample)
                if owned and sample['selected_ac'] != BEST:
                    # Even if the user later reselects BEST, that choice is theirs.
                    RECORD.unlink()
                    owned = False
                    report['recovery'] = 'superseded'
                error = violation(expected, sample) or effective_error(e['mode'] for e in events)
                if any(e['source'] != 0 for e in report['supply']):
                    error = 'AC disconnected'
                if error and 'error' not in report:
                    report['error'] = error
                    SUSPENDED.write_text(f'{run}: {error}')
                if len(samples) == 1:
                    if error:
                        raise RuntimeError(error)
                    path.write_text(json.dumps(report))
                    print(os.getpid(), flush=True)
                if stopped.is_set():
                    break
                if time.monotonic() >= deadline:
                    raise RuntimeError('Power guard deadline')
                stopped.wait(.25)
        report['end'] = samples[-1]
    except Exception as exc:
        report['error'] = str(exc)
        raise
    finally:
        try:
            if owned:
                report['recovery'] = recover(RECORD)
            report['after'] = state()
            if samples and violation(before, report['after']):
                report.setdefault('error', 'Power state changed before cleanup completed')
                SUSPENDED.write_text(f"{run}: {report['error']}")
        finally:
            path.write_text(json.dumps(report, indent=2))


@contextmanager
def monitor(run, seconds, controlled, performance, metadata):
    if not controlled or os.name != 'nt':
        yield
        return
    with subprocess.Popen([sys.executable, __file__, 'watch', str(run), str(seconds), str(int(performance))],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, creationflags=subprocess.CREATE_NO_WINDOW) as guard:
        try:
            pid = guard.stdout.readline().strip()
            if not pid.isdigit():
                path = run / 'power.json'
                reason = json.loads(path.read_text()).get('error') if path.exists() else None
                raise RuntimeError(reason or f'Power preflight failed. Inspect {run}, {RECORD} and {SUSPENDED}')
            metadata['power_pid'] = int(pid)
            metadata['power_launcher_pid'] = guard.pid
            yield
        finally:
            guard.stdin.close()
            metadata['power_exit_code'] = guard.wait()
    report = json.loads((run / 'power.json').read_text())
    metadata['power'] = {k: v for k, v in report.items() if k != 'samples'}
    if guard.returncode or not report.get('end') or report.get('error'):
        metadata['error'] = report.get('error', 'Power guard failed')


if __name__ == '__main__':
    if len(sys.argv) == 5 and sys.argv[1] == 'watch':
        watch(Path(sys.argv[2]), float(sys.argv[3]), sys.argv[4] == '1')
    elif sys.argv[1:] == ['--recover']:
        print(recover(RECORD))
    else:
        changes = []
        with notifications(changes):
            print(json.dumps(dict(state(), effective=changes, pending=RECORD.exists(), suspended=SUSPENDED.exists())))
