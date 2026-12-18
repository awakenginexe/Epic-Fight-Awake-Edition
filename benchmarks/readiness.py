"""Lightweight bounded host readiness checks before launching physical Minecraft benchmarks."""
import argparse
import json
import os
import shutil
import subprocess
import time

import power

POWERSHELL_METRICS_SCRIPT = r"""
$os = Get-CimInstance Win32_OperatingSystem
$freeMb = [math]::Round($os.FreePhysicalMemory / 1024.0, 1)
$commitPct = [math]::Round((($os.TotalVirtualMemorySize - $os.FreeVirtualMemory) * 100.0) / [math]::Max(1, $os.TotalVirtualMemorySize), 2)
$cpuRows = Get-CimInstance Win32_PerfFormattedData_PerfOS_Processor -Filter "Name='_Total'" -ErrorAction SilentlyContinue
$cpuPct = if ($cpuRows) { [double]$cpuRows.PercentProcessorTime } else { -1.0 }
$memPerf = Get-CimInstance Win32_PerfFormattedData_PerfOS_Memory -ErrorAction SilentlyContinue
$pagesIn = if ($memPerf) { [double]$memPerf.PagesInputPersec } else { -1.0 }
$javaCount = (Get-Process java,javaw -ErrorAction SilentlyContinue | Measure-Object).Count
$gpus = @(Get-CimInstance Win32_VideoController | ForEach-Object { @{ name = $_.Name; status = $_.Status; driver = $_.DriverVersion } })
@{
    free_mb = $freeMb
    commit_pct = $commitPct
    cpu_pct = $cpuPct
    pages_input_sec = $pagesIn
    java_processes = $javaCount
    gpus = $gpus
} | ConvertTo-Json -Depth 4 -Compress
"""


def probe_host_metrics():
    """Read memory, paging, CPU, Java processes, and GPU PnP status on Windows without altering host settings."""
    if os.name != 'nt':
        free_gb = shutil.disk_usage('.').free / (1024 ** 3)
        return {'free_mb': 8192.0, 'commit_pct': 0.0, 'cpu_pct': 0.0, 'pages_input_sec': 0.0,
                'java_processes': 0, 'disk_free_gb': round(free_gb, 2), 'gpus': []}
    shell = shutil.which('pwsh') or shutil.which('powershell')
    if not shell:
        raise RuntimeError('Windows PowerShell is required for host readiness checks')
    flags = getattr(subprocess, 'CREATE_NO_WINDOW', 0)
    raw = subprocess.check_output(
        [shell, '-NoProfile', '-Command', POWERSHELL_METRICS_SCRIPT],
        text=True, encoding='utf-8', timeout=15, creationflags=flags
    ).strip()
    data = json.loads(raw)
    data['disk_free_gb'] = round(shutil.disk_usage('.').free / (1024 ** 3), 2)
    return data


def read_power_state():
    if os.name != 'nt':
        return {'ac': 1, 'saver': 0, 'suspended': False, 'pending': False}
    data = power.state()
    data['pending'] = power.RECORD.exists()
    data['suspended'] = power.SUSPENDED.exists()
    return data


def evaluate_once(min_free_mb=4500.0, min_disk_gb=5.0, max_cpu_pct=18.0, max_pages_sec=200.0,
                  probe_power=read_power_state, probe_host=probe_host_metrics):
    pwr = probe_power()
    host = probe_host()
    errors = []
    warnings = []

    if pwr.get('ac') != 1:
        errors.append('AC power is not online')
    if pwr.get('saver') != 0:
        errors.append('Windows Battery Saver is active')
    if pwr.get('suspended'):
        errors.append('Power monitor is suspended from a prior scheme change')
    if pwr.get('pending'):
        errors.append('Pending power recovery state exists')
    if host.get('java_processes', 0) > 0:
        errors.append(f"{host['java_processes']} java/javaw process(es) already running")
    if host.get('free_mb', 0.0) < min_free_mb:
        errors.append(f"Available physical memory {host.get('free_mb')} MB < {min_free_mb} MB")
    if host.get('disk_free_gb', 0.0) < min_disk_gb:
        errors.append(f"Available disk {host.get('disk_free_gb')} GB < {min_disk_gb} GB")

    for gpu in host.get('gpus') or []:
        if gpu.get('status') and gpu['status'] != 'OK':
            errors.append(f"GPU {gpu.get('name')} status={gpu.get('status')}")

    cpu = host.get('cpu_pct', -1.0)
    if cpu >= 0 and cpu > max_cpu_pct:
        warnings.append(f'Background CPU {cpu:.1f}% > {max_cpu_pct:.1f}%')
    pages = host.get('pages_input_sec', -1.0)
    if pages >= 0 and pages > max_pages_sec:
        warnings.append(f'Page inputs/sec {pages:.1f} > {max_pages_sec:.1f}')

    return {
        'ready': not errors,
        'settled': not errors and not warnings,
        'errors': errors,
        'warnings': warnings,
        'power': pwr,
        'host': host,
    }


def wait_until_ready(max_wait_s=45.0, poll_s=5.0, **kwargs):
    deadline = time.monotonic() + max_wait_s
    waits = 0
    while True:
        state = evaluate_once(**kwargs)
        if state['errors'] or state['settled'] or time.monotonic() >= deadline:
            state['waits'] = waits
            return state
        waits += 1
        time.sleep(min(poll_s, max(0.1, deadline - time.monotonic())))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--max-wait', type=float, default=45.0)
    p.add_argument('--poll', type=float, default=5.0)
    p.add_argument('--min-free-mb', type=float, default=4500.0)
    p.add_argument('--min-disk-gb', type=float, default=5.0)
    p.add_argument('--max-cpu-pct', type=float, default=18.0)
    p.add_argument('--max-pages-sec', type=float, default=200.0)
    args = p.parse_args()
    result = wait_until_ready(
        max_wait_s=args.max_wait, poll_s=args.poll,
        min_free_mb=args.min_free_mb, min_disk_gb=args.min_disk_gb,
        max_cpu_pct=args.max_cpu_pct, max_pages_sec=args.max_pages_sec,
    )
    print(json.dumps(result, indent=2))
    if not result['ready']:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
