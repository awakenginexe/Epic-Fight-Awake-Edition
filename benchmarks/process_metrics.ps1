param(
    [Parameter(Mandatory)] [int] $GameProcessId,
    [Parameter(Mandatory)] [string] $OutputPath,
    [ValidateRange(1, 3600)] [int] $MaxSeconds = 180,
    [switch] $HostTelemetry
)

# Per-process Windows telemetry. GPU counters depend on WDDM and are optional.
$counterPaths = @('\GPU Engine(*)\Utilization Percentage', '\GPU Process Memory(*)\Dedicated Usage')
if ($HostTelemetry) {
    $counterPaths += @('\Processor(_Total)\% Processor Time', '\Processor Information(_Total)\Processor Frequency',
        '\Processor Information(_Total)\% Processor Performance', '\System\Processor Queue Length',
        '\Memory\Available MBytes', '\Memory\% Committed Bytes In Use',
        '\Memory\Pages Input/sec', '\Memory\Page Reads/sec', '\Paging File(_Total)\% Usage')
    $nvidia = Get-Command nvidia-smi -ErrorAction SilentlyContinue
}
$counterToken = "^pid_${GameProcessId}_"
$clock = [Diagnostics.Stopwatch]::StartNew()
$priorCpu = $null
$priorTime = 0.0
$logicalProcessors = [Environment]::ProcessorCount
$rows = [Collections.Generic.List[object]]::new()

while ($clock.Elapsed.TotalSeconds -lt $MaxSeconds) {
    $gameProcess = Get-Process -Id $GameProcessId -ErrorAction SilentlyContinue
    if ($null -eq $gameProcess) { break }
    $begin = $clock.ElapsedMilliseconds
    $samples = (Get-Counter -Counter $counterPaths -ErrorAction SilentlyContinue).CounterSamples
    $counterMs = $clock.ElapsedMilliseconds - $begin
    $perProcess = $samples | Where-Object { $_.InstanceName -match $counterToken -and $_.Status -eq 0 }
    $engines = $perProcess | Where-Object { $_.Path -like '*\utilization percentage' }
    $memory = $perProcess | Where-Object { $_.Path -like '*\dedicated usage' }
    $hostCounters = @{}
    if ($HostTelemetry) {
        foreach ($value in $samples) {
            if ($value.Status -eq 0 -and ($value.InstanceName -eq '_total' -or $value.Path -like '*\processor queue length' -or $value.Path -like '*\memory\*')) {
                $hostCounters[$value.Path.Split('\')[-1]] = $value.CookedValue
            }
        }
    }
    $gpu = $null
    $query = $clock.ElapsedMilliseconds
    if ($nvidia) {
        $clocks = @(& $nvidia.Source '--query-gpu=clocks.gr,clocks.mem,temperature.gpu,memory.used,utilization.gpu,power.draw,clocks_event_reasons.active' '--format=csv,noheader,nounits' 2>$null)
        if ($LASTEXITCODE -eq 0 -and $clocks.Count -eq 1) {
            $gpu = @($clocks[0] -split ',\s*' -replace '^\[N/A\]$', '')
        }
    }
    $at = $clock.Elapsed.TotalSeconds
    $cpu = $gameProcess.TotalProcessorTime.TotalSeconds
    $cpuShare = if ($null -ne $priorCpu -and $at -gt $priorTime) {
        [Math]::Round(100.0 * ($cpu - $priorCpu) / (($at - $priorTime) * $logicalProcessors), 3)
    }
    $rows.Add([pscustomobject]@{
        epoch_ms = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        counters_ms = $counterMs
        filtering_ms = $query - $begin - $counterMs
        nvidia_ms = $clock.ElapsedMilliseconds - $query
        cpu_machine_pct = $cpuShare
        working_set_bytes = $gameProcess.WorkingSet64
        private_commit_bytes = $gameProcess.PrivateMemorySize64
        gpu_busiest_engine_pct = if ($engines) { ($engines | Measure-Object CookedValue -Maximum).Maximum }
        gpu_dedicated_bytes = if ($memory) { ($memory | Measure-Object CookedValue -Sum).Sum }
        host_cpu_pct = $hostCounters['% processor time']
        background_cpu_pct = if ($null -ne $cpuShare -and $hostCounters.ContainsKey('% processor time')) {
            [Math]::Max(0.0, $hostCounters['% processor time'] - $cpuShare)
        }
        cpu_reported_mhz = $hostCounters['processor frequency']
        cpu_performance_pct = $hostCounters['% processor performance']
        cpu_queue = $hostCounters['processor queue length']
        available_mb = $hostCounters['available mbytes']
        committed_pct = $hostCounters['% committed bytes in use']
        pages_input_sec = $hostCounters['pages input/sec']
        page_reads_sec = $hostCounters['page reads/sec']
        pagefile_pct = $hostCounters['% usage']
        gpu_core_mhz = if ($gpu) { $gpu[0] }
        gpu_memory_mhz = if ($gpu) { $gpu[1] }
        gpu_temperature_c = if ($gpu) { $gpu[2] }
        gpu_used_mib = if ($gpu) { $gpu[3] }
        gpu_utilization_pct = if ($gpu) { $gpu[4] }
        gpu_power_w = if ($gpu) { $gpu[5] }
        gpu_clock_reasons = if ($gpu) { $gpu[6] }
    })
    $priorCpu = $cpu
    $priorTime = $at
    Start-Sleep -Milliseconds 1000
}

$rows | Export-Csv -LiteralPath $OutputPath -NoTypeInformation -Encoding utf8
