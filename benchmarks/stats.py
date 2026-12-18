"""Summarize frame or server tick durations in milliseconds from a CSV column."""
import argparse
import csv
import json
import math
import os
import re
import statistics
import subprocess


def power_scheme():
    """Read the locale-independent Windows scheme GUID outside the game lifetime."""
    if os.name != 'nt' or 'SystemRoot' not in os.environ:
        return None
    exe = os.path.join(os.environ['SystemRoot'], 'System32', 'powercfg.exe')
    try:
        output = subprocess.check_output([exe, '/getactivescheme'], timeout=2, stderr=subprocess.DEVNULL,
                                         creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
    except (OSError, subprocess.SubprocessError):
        return None
    match = re.search(rb'\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\b', output, re.I)
    return match.group().decode('ascii').lower() if match else None


def summarize(values, kind):
    values = sorted(values)
    if not values or any(not math.isfinite(x) or x <= 0 for x in values):
        raise ValueError('durations must be finite positive numbers and not empty')
    def percentile(p):
        return values[max(0, math.ceil(p * len(values)) - 1)]
    mean = statistics.mean(values)
    result = {'samples': len(values), 'mean_ms': mean, 'p50_ms': percentile(.5),
              'p95_ms': percentile(.95), 'p99_ms': percentile(.99)}
    if kind == 'frame':
        slow = values[-max(1, math.ceil(len(values) * .01)):]
        result.update(fps=1000 / mean, one_percent_low_fps=1000 / statistics.mean(slow))
    elif kind == 'tick':
        result.update(mspt=mean, tps=min(20, 1000 / mean))
    else:
        raise ValueError('kind must be frame or tick')
    return result


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('csv'); p.add_argument('--column', required=True)
    p.add_argument('--kind', choices=['frame', 'tick'], required=True)
    args = p.parse_args()
    with open(args.csv, newline='', encoding='utf-8-sig') as f:
        result = summarize([float(row[args.column]) for row in csv.DictReader(f)], args.kind)
    print(json.dumps(result, indent=2))

if __name__ == '__main__': main()
