[CmdletBinding()]
param(
    [string]$Adb = "adb",
    [string]$Binary = "$PSScriptRoot/app/build/generated/overlay-assets/arm64-v8a/ovl",
    [string]$Replay,
    [string]$OutputDirectory = (Join-Path ([IO.Path]::GetTempPath()) ("ovl-verify-" + [guid]::NewGuid().ToString("N"))),
    [switch]$Record
)

$ErrorActionPreference = "Stop"
$adbPath = (Get-Command $Adb -CommandType Application).Source
$deviceDir = "/data/local/tmp/ovl-test-" + [guid]::NewGuid().ToString("N")
$processId = $null
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$OutputDirectory = (Resolve-Path -LiteralPath $OutputDirectory).Path

function Invoke-Adb([string[]]$Arguments) {
    $result = & $adbPath @Arguments
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed ($LASTEXITCODE): $Arguments" }
    $result
}

function Invoke-Root([string]$Command) {
    $escaped = $Command.Replace("'", "'\''")
    Invoke-Adb @("shell", "su -c '$escaped'")
}

function Read-Status {
    (Invoke-Root "cat $deviceDir/status.json") | ConvertFrom-Json
}

function Wait-Visibility([bool]$Visible) {
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        $current = Read-Status
        if ($current.visible -eq $Visible) { return $current }
        Start-Sleep -Milliseconds 100
    }
    throw "Visibility did not reach $Visible"
}

function Save-Screenshot([string]$Path) {
    # Windows PowerShell 的 > 会转码，直接复制 ADB 的字节流。
    $info = New-Object Diagnostics.ProcessStartInfo
    $info.FileName = $adbPath
    $info.Arguments = "exec-out screencap -p"
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $adbProcess = [Diagnostics.Process]::Start($info)
    try {
        $stream = [IO.File]::Create($Path)
        try { $adbProcess.StandardOutput.BaseStream.CopyTo($stream) }
        finally { $stream.Dispose() }
        $adbProcess.WaitForExit()
        if ($adbProcess.ExitCode -ne 0) { throw "screencap failed" }
    } finally { $adbProcess.Dispose() }
}

function Test-Screenshots($Bounds, [string]$Shown, [string]$Hidden) {
    Add-Type -AssemblyName System.Drawing
    $a = [Drawing.Bitmap]::new($Shown)
    $b = [Drawing.Bitmap]::new($Hidden)
    try {
        $differences = 0
        for ($y = $Bounds.y; $y -lt ($Bounds.y + $Bounds.height); $y++) {
            for ($x = $Bounds.x; $x -lt ($Bounds.x + $Bounds.width); $x++) {
                if ($a.GetPixel($x, $y).ToArgb() -ne $b.GetPixel($x, $y).ToArgb()) { $differences++ }
            }
        }
        [pscustomobject]@{
            pixels = $Bounds.width * $Bounds.height
            different_pixels = $differences
            x = $Bounds.x
            y = $Bounds.y
            width = $Bounds.width
            height = $Bounds.height
        }
    } finally {
        $a.Dispose()
        $b.Dispose()
    }
}

function Measure-CPU([string]$DevicePid) {
    $elapsed = [Diagnostics.Stopwatch]::StartNew()
    $first = Invoke-Root "cat /proc/$DevicePid/task/*/schedstat"
    Start-Sleep -Seconds 5
    $last = Invoke-Root "cat /proc/$DevicePid/task/*/schedstat"
    $elapsed.Stop()
    $beforeNs = ($first | ForEach-Object { [long](($_ -split '\s+')[0]) } | Measure-Object -Sum).Sum
    $afterNs = ($last | ForEach-Object { [long](($_ -split '\s+')[0]) } | Measure-Object -Sum).Sum
    [math]::Round(100 * ($afterNs - $beforeNs) / ($elapsed.Elapsed.TotalSeconds * 1e9), 3)
}

function Save-Recording([string]$Name) {
    # 录屏文件要由 shell UID 导出，保留动态名称以免覆盖别的测试。
    $clip = "$deviceDir-$Name.mp4"
    try {
        Invoke-Adb @("shell", "screenrecord --time-limit 2 --bit-rate 20000000 $clip") | Out-Null
        Invoke-Adb @("pull", $clip, (Join-Path $OutputDirectory "$Name.mp4")) | Out-Null
    } finally { Invoke-Adb @("shell", "rm -f $clip") | Out-Null }
}

if (-not (Test-Path -LiteralPath $Binary -PathType Leaf)) { throw "Overlay binary missing: $Binary" }
try {
    Write-Host "## Standalone startup"
    Invoke-Root "mkdir -m 700 $deviceDir"
    # ADB push 由 shell UID 执行，文件先放在临时目录旁，再由 root 移入。
    Invoke-Adb @("push", (Resolve-Path -LiteralPath $Binary).Path, "$deviceDir.bin") | Out-Null
    if ($Replay) { Invoke-Adb @("push", (Resolve-Path -LiteralPath $Replay).Path, "$deviceDir.replay") | Out-Null }
    Invoke-Adb @("shell", "am start -a android.settings.SETTINGS") | Out-Null
    $processId = Invoke-Root "mv $deviceDir.bin $deviceDir/ovl && chmod 700 $deviceDir/ovl && (cd $deviceDir || exit; ./ovl --dir $deviceDir --socket $deviceDir/test.sock --w 520 --h 260 --x 100 --y 1750 --perf 1 </dev/null >run.log 2>&1 & echo `$!)"
    if ("$processId" -notmatch '^\d+$') { throw "Did not receive the overlay PID: $processId" }
    Start-Sleep -Milliseconds 600
    $bounds = Read-Status
    $processId = $bounds.pid
    $bounds | ConvertTo-Json -Compress
    if (-not $bounds.visible -or $bounds.renders -ne 1) { throw "Initial scene did not render" }
    $layer = Invoke-Adb @("shell", "dumpsys SurfaceFlinger | grep 'ovl-panel.*pid=$processId uid=0'")
    $layer
    if (($layer -join "`n") -notmatch 'ovl-panel#\d+.*z=134217727') {
        throw "SurfaceFlinger did not report the expected root layer and Z order"
    }

    if ($Replay) {
        Write-Host "## Drag latency"
        Invoke-Root "mv $deviceDir.replay $deviceDir/replay && chmod 700 $deviceDir/replay && $deviceDir/replay"
        Start-Sleep -Milliseconds 150
        $drag = Read-Status
        $drag | ConvertTo-Json -Compress
        if ($drag.drag_samples -lt 200 -or $drag.drag_p95_us -gt 8000 -or $drag.renders -ne $bounds.renders) {
            throw "Drag failed the sample, latency, or redraw check"
        }
        Invoke-Root "cat $deviceDir/run.log" | Set-Content (Join-Path $OutputDirectory "drag.log") -Encoding utf8
        $bounds = $drag
    }

    Write-Host "## Idle CPU"
    Invoke-Adb @("shell", "top -b -n1 -p $processId") | Select-Object -Last 4
    $idle = Measure-CPU "$processId"
    "idle_cpu_percent=$idle"
    if ($idle -ge 1) { throw "Idle CPU exceeded 1%" }

    Write-Host "## Capture comparison"
    $shown = Join-Path $OutputDirectory "shown.png"
    $hidden = Join-Path $OutputDirectory "hidden.png"
    Save-Screenshot $shown
    if ($Record) { Save-Recording "shown" }
    Invoke-Root "printf 0 > $deviceDir/visible"
    Wait-Visibility $false | Out-Null
    Start-Sleep -Milliseconds 200
    Save-Screenshot $hidden
    if ($Record) { Save-Recording "hidden" }
    $difference = Test-Screenshots $bounds $shown $hidden
    $difference | ConvertTo-Json -Compress
    if ($difference.different_pixels -ne 0) { throw "Capture comparison differs inside the overlay rectangle" }

    Invoke-Root "printf 1 > $deviceDir/visible"
    Wait-Visibility $true | Out-Null
    Invoke-Root "kill -TERM $processId"
    Start-Sleep -Milliseconds 200
    $gone = Invoke-Adb @("shell", "if [ -d /proc/$processId ]; then echo running; else echo exited; fi")
    if ($gone -ne "exited") { throw "Overlay did not exit on SIGTERM" }
    $remainingLayer = Invoke-Adb @("shell", "dumpsys SurfaceFlinger | grep 'ovl-panel.*pid=$processId ' || true")
    if ($remainingLayer) { throw "SurfaceFlinger retained a layer after the process exited" }
    $processId = $null
    "output_directory=$OutputDirectory"
} finally {
    if ("$processId" -match '^\d+$') {
        Invoke-Root "if [ -d /proc/$processId ]; then kill -TERM $processId; fi" | Out-Null
    }
    Invoke-Root "rm -f $deviceDir.bin $deviceDir.replay $deviceDir/ovl $deviceDir/replay $deviceDir/run.log $deviceDir/status.json $deviceDir/status.json.tmp $deviceDir/visible $deviceDir/test.sock; if [ -d $deviceDir ]; then rmdir $deviceDir; fi" | Out-Null
}
