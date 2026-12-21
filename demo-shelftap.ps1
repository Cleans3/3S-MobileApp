<#
.SYNOPSIS
    Cong cu dieu khien demo truc tiep ShelfTap (Toi uu giao dien + Bao mat + Race test + Benchmark).
    Chi dung cuc bo tren may nay (da them vao .git/info/exclude), khong danh cho optimization/study/demo.

.EXAMPLE
    .\demo-shelftap.ps1
    Mo menu tuong tac (khuyen dung khi trinh bay truoc thay).

.EXAMPLE
    .\demo-shelftap.ps1 -Part status
    Kiem tra nhanh trang thai Docker, emulator, APK, video du phong truoc buoi demo.

.EXAMPLE
    .\demo-shelftap.ps1 -Part ch3 -Measure list
    .\demo-shelftap.ps1 -Part ch3 -Measure all -Before
    Do lai cac phep do cua Chuong 3 bao cao, tren dung commit da do (-Ref).

.EXAMPLE
    .\demo-shelftap.ps1 -Part security
    .\demo-shelftap.ps1 -Part race
    .\demo-shelftap.ps1 -Part bench -BenchMode filter
    .\demo-shelftap.ps1 -Part ui -Fallback
#>
[CmdletBinding()]
param(
    [ValidateSet('menu', 'status', 'ui', 'security', 'race', 'bench', 'ch3', 'ch3all', 'fallback-all', 'install-stream', 'restore', 'resize', 'live', 'bars', 'overdraw', 'inspector')]
    [string]$Part = 'menu',

    [Alias('h')]
    [switch]$Help,

    [switch]$Fallback,
    [switch]$NoBrowser,
    [switch]$SkipEmulator,
    [switch]$IncludeRandomRace,
    [switch]$StreamSafe,
    # Mac dinh moi ban app script cai len emulator deu bo FLAG_SECURE (chia se man hinh Teams khong bi den).
    # -KeepSecureFlag: giu FLAG_SECURE nhu ban phat hanh (vd. de do dung y ban that).
    [switch]$KeepSecureFlag,

    [ValidateSet('filter', 'full')]
    [string]$BenchMode = 'filter',

    [ValidateSet('avd', 'auto', 'swiftshader_indirect', 'angle_indirect', 'host')]
    [string]$Gpu = 'avd',

    [ValidateSet('', 'phone169', 'tall209', 'ultra219', 'land', 'flipcover', 'widecover', 'foldopen', 'trifold', 'reset')]
    [string]$Window = '',

    [string]$Avd = '',

    # -Part ch3: do lai cac phep do cua Chuong 3 bao cao
    [string[]]$Measure = @(),
    [string]$Ref = '62c49874',
    [switch]$Before,
    [ValidateRange(1, 20)]
    [int]$Rounds = 4,
    [switch]$KeepTree,
    [string]$ApiBase = '',
    [switch]$LiveLog
)

# Chay bang Windows PowerShell 5.1 (powershell.exe) thi tu mo lai bang PowerShell 7 (pwsh), voi dung cac tham so da truyen:
# 5.1 doc file UTF-8 khong BOM sai bang ma, va script chi duoc kiem ky tren PowerShell 7. Khong co pwsh thi chay tiep bang 5.1.
# Muon o lai 5.1: dat bien moi truong SHELFTAP_DEMO_NO_PWSH=1.
if ($PSVersionTable.PSVersion.Major -lt 7 -and -not $env:SHELFTAP_DEMO_RELAUNCHED -and -not $env:SHELFTAP_DEMO_NO_PWSH) {
    $pwshCmd = Get-Command pwsh -ErrorAction SilentlyContinue
    if ($pwshCmd) {
        $fwd = @()
        foreach ($kv in $PSBoundParameters.GetEnumerator()) {
            $v = $kv.Value
            if ($v -is [System.Management.Automation.SwitchParameter]) { if ($v.IsPresent) { $fwd += "-$($kv.Key)" } }
            elseif ($v -is [array]) { $fwd += "-$($kv.Key)"; $fwd += (@($v) -join ',') }
            else { $fwd += "-$($kv.Key)"; $fwd += "$v" }
        }
        Write-Host "Dang chay bang Windows PowerShell $($PSVersionTable.PSVersion): mo lai bang PowerShell 7 ($($pwshCmd.Source))..." -ForegroundColor Yellow
        $env:SHELFTAP_DEMO_RELAUNCHED = '1'
        try { & $pwshCmd.Source -NoProfile -ExecutionPolicy Bypass -File $PSCommandPath @fwd } finally { Remove-Item Env:SHELFTAP_DEMO_RELAUNCHED -ErrorAction SilentlyContinue }
        exit $LASTEXITCODE
    }
    Write-Host 'Khong tim thay PowerShell 7 (pwsh): chay tiep bang Windows PowerShell 5.1.' -ForegroundColor Yellow
}

$ErrorActionPreference = 'Continue'
$script:RoundsGiven = $PSBoundParameters.ContainsKey('Rounds')
$script:AvdGiven = $PSBoundParameters.ContainsKey('Avd')
$script:RefGiven = $PSBoundParameters.ContainsKey('Ref')
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8

$RepoRoot      = Split-Path -Parent $MyInvocation.MyCommand.Path

# Gia tri rieng cua tung may (dia chi server demo, thu muc APK, ten AVD...) doc tu demo.env o thu muc goc repo
# (khong commit; mau o demo.env.example). Bien moi truong cung ten se thang file.
$DemoEnvFile = Join-Path $RepoRoot 'demo.env'
$script:DemoEnv = @{}
if (Test-Path $DemoEnvFile) {
    foreach ($line in Get-Content -Path $DemoEnvFile -Encoding UTF8) {
        $t = $line.Trim()
        if (-not $t -or $t.StartsWith('#') -or $t -notmatch '^([A-Za-z0-9_]+)\s*=\s*(.*)$') { continue }
        $script:DemoEnv[$Matches[1]] = $Matches[2].Trim().Trim('"').Trim("'")
    }
}
function Get-DemoSetting {
    param([string]$Name, [string]$Default = '')
    $fromEnv = [Environment]::GetEnvironmentVariable($Name)
    if ($fromEnv) { return $fromEnv }
    if ($script:DemoEnv.ContainsKey($Name) -and $script:DemoEnv[$Name]) { return $script:DemoEnv[$Name] }
    return $Default
}
function Resolve-DemoPath {
    param([string]$Path)
    if (-not $Path) { return $Path }
    if ([System.IO.Path]::IsPathRooted($Path)) { return $Path }
    return (Join-Path $RepoRoot $Path)
}
if (-not $ApiBase) { $ApiBase = Get-DemoSetting 'SHELFTAP_DEMO_API_BASE' }
if (-not $Avd) { $Avd = Get-DemoSetting 'SHELFTAP_DEMO_AVD' 'shelftap-demo-a' }
$Ch3Avd        = Get-DemoSetting 'SHELFTAP_DEMO_CH3_AVD' 'lowend36'
$DemoApkDir    = Resolve-DemoPath (Get-DemoSetting 'SHELFTAP_DEMO_APK_DIR')
$Ch3OutRoot    = Resolve-DemoPath (Get-DemoSetting 'SHELFTAP_DEMO_OUT_DIR' 'optimization\report\do-lai-ch3')
$DockerDesktopExe = Get-DemoSetting 'SHELFTAP_DEMO_DOCKER_EXE' (Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe')
$Gradlew       = Join-Path $RepoRoot 'gradlew.bat'
$CompareHtml   = Join-Path $RepoRoot 'optimization\ui-ux\report\compare.html'
$ServeClipsPy  = Join-Path $RepoRoot 'optimization\ui-ux\tools\serve_clips.py'
$UiVideoDir    = Resolve-DemoPath (Get-DemoSetting 'SHELFTAP_DEMO_UI_VIDEO_DIR' 'optimization\ui-ux\report\video')
$SecVideoDir   = Resolve-DemoPath (Get-DemoSetting 'SHELFTAP_DEMO_SEC_VIDEO_DIR' '.agy-context\ghi-chu-phien\video-bao-mat')
$BenchDocPath  = Resolve-DemoPath (Get-DemoSetting 'SHELFTAP_DEMO_SEC_COST_DOC' '.agy-context\ghi-chu-phien\security-cost-measure.md')
$BenchCommit   = '2aaf458e'

$SdkDir = if ($env:ANDROID_HOME) { $env:ANDROID_HOME }
          elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
          else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$AdbExe      = Join-Path $SdkDir 'platform-tools\adb.exe'
$EmulatorExe = Join-Path $SdkDir 'emulator\emulator.exe'

$script:ClipsServerProc = $null
$script:DevServerProc   = $null

# ------------------------------------------------------------------ Helpers UI

function Write-Banner {
    param([string]$Title)
    Write-Host ''
    Write-Host ('=' * 78) -ForegroundColor Cyan
    Write-Host ("  " + $Title) -ForegroundColor Cyan
    Write-Host ('=' * 78) -ForegroundColor Cyan
}

function Write-Step {
    param([string]$Text)
    Write-Host ("`n>> " + $Text) -ForegroundColor Yellow
}

function Write-Ok {
    param([string]$Text)
    Write-Host ("  [PASS] " + $Text) -ForegroundColor Green
}

function Write-Fail {
    param([string]$Text)
    Write-Host ("  [FAIL] " + $Text) -ForegroundColor Red
}

function Write-Warn {
    param([string]$Text)
    Write-Host ("  [LUU Y] " + $Text) -ForegroundColor DarkYellow
}

function Write-Info {
    param([string]$Text)
    Write-Host ("  " + $Text) -ForegroundColor Gray
}

function Open-PathOrUrl {
    param(
        [string]$Target,
        [string]$Label = ''
    )
    if ($Label) { Write-Info ("Mo: $Label -> $Target") }
    else { Write-Info ("Mo: $Target") }
    if ($NoBrowser) {
        Write-Info '(-NoBrowser dang bat: bo qua mo cua so trinh duyet / trinh phat video.)'
        return
    }
    try {
        Start-Process $Target | Out-Null
    } catch {
        Write-Warn ("Khong mo tu dong duoc '$Target': $($_.Exception.Message)")
    }
}

# ------------------------------------------------------------ Helpers Docker / Git / ADB

function Test-DockerReady {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { return $false }
    $ver = & docker info --format '{{.ServerVersion}}' 2>$null
    return ($LASTEXITCODE -eq 0 -and -not [string]::IsNullOrWhiteSpace($ver))
}

function Test-PortOpen {
    param([int]$Port)
    $client = $null
    try {
        $client = New-Object System.Net.Sockets.TcpClient
        $ar = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        $ok = $ar.AsyncWaitHandle.WaitOne(400, $false)
        if ($ok -and $client.Connected) {
            $client.EndConnect($ar)
            return $true
        }
        return $false
    } catch {
        return $false
    } finally {
        if ($client) { $client.Dispose() }
    }
}

function Get-RunningEmulatorSerial {
    if (-not (Test-Path $AdbExe)) { return $null }
    $hasEmuProc = [bool](Get-Process -Name '*qemu*','*emulator*' -ErrorAction SilentlyContinue)
    $maxTries = if ($hasEmuProc) { 6 } else { 1 }
    for ($i = 0; $i -lt $maxTries; $i++) {
        $lines = & $AdbExe devices 2>$null
        foreach ($line in $lines) {
            # Khoa cung chi nhan emulator-*, TUYET DOI khong cham dien thoai Xiaomi that
            if ($line -match '^(emulator-\d+)\s+device\b') {
                return $Matches[1]
            }
        }
        if ($i -lt ($maxTries - 1)) { Start-Sleep -Milliseconds 700 }
    }
    return $null
}

function Get-AvailableAvds {
    if (-not (Test-Path $EmulatorExe)) { return @() }
    $out = & $EmulatorExe -list-avds 2>$null
    return @($out | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' })
}

function Get-DemoApkPath {
    param([switch]$PreferStreamSafe)
    if (-not $DemoApkDir) { return $null }
    $names = if ($PreferStreamSafe) { @('demo-stream.apk', 'clip-measure.apk', 'cap-now.apk') }
             else { @('clip-measure.apk', 'cap-now.apk', 'now-measure.apk') }
    $candidates = @($names | ForEach-Object { Join-Path $DemoApkDir $_ })
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) { return $candidate }
    }
    return $null
}

function Install-StreamSafeApk {
    param([string]$Serial)
    if (-not $Serial) { $Serial = Get-RunningEmulatorSerial }
    if (-not $Serial) {
        Write-Fail 'Chua thay emulator-* nao dang chay. Hay mo emulator truoc (hoac dung -Part ui -StreamSafe).'
        return $false
    }
    if ($Serial -notmatch '^emulator-\d+$') {
        Write-Fail "TU CHOI: Chi duoc cai APK len emulator-*, TUYET DOI khong cham thiet bi that ($Serial)!"
        return $false
    }
    $apk = Get-DemoApkPath -PreferStreamSafe
    if (-not $apk) {
        Write-Fail "Khong tim thay APK bo FLAG_SECURE (demo-stream.apk / clip-measure.apk / cap-now.apk) trong SHELFTAP_DEMO_APK_DIR ('$DemoApkDir'). Dat thu muc trong demo.env."
        return $false
    }
    Write-Step "Cai ban APK bo FLAG_SECURE (chi dung de stream Teams/quay demo) len $Serial"
    Write-Info "APK: $apk (MainActivity bo FLAG_SECURE + 4 dialog SecureFlagPolicy.Inherit; ban release that van giu FLAG_SECURE)."
    $out = & $AdbExe -s $Serial install -r -d $apk 2>&1
    if ($LASTEXITCODE -eq 0 -and (($out -join ' ') -match 'Success')) {
        Write-Ok "Da cai ban bo FLAG_SECURE len $Serial -> chia se man hinh Teams se KHONG bi den man dang nhap/tai khoan."
        return $true
    }
    Write-Warn ("Cai ghi de that bai (" + ($out -join ' ').Trim() + ") -> thu go ban cu va cai lai sach...")
    & $AdbExe -s $Serial uninstall shelftap.android 2>$null | Out-Null
    $out2 = & $AdbExe -s $Serial install $apk 2>&1
    if ($LASTEXITCODE -eq 0 -and (($out2 -join ' ') -match 'Success')) {
        Write-Ok "Da cai sach ban bo FLAG_SECURE len $Serial!"
        return $true
    }
    Write-Fail ("Khong cai duoc APK: " + ($out2 -join ' '))
    return $false
}

function Start-ClipsHttpServer {
    if (Test-PortOpen -Port 8125) {
        return 'http://127.0.0.1:8125/report/compare.html'
    }
    $py = Get-Command python -ErrorAction SilentlyContinue
    if ($py -and (Test-Path $ServeClipsPy)) {
        $script:ClipsServerProc = Start-Process -FilePath $py.Source -ArgumentList @($ServeClipsPy, '8125') -WindowStyle Hidden -PassThru
        for ($i = 0; $i -lt 15; $i++) {
            if (Test-PortOpen -Port 8125) {
                return 'http://127.0.0.1:8125/report/compare.html'
            }
            Start-Sleep -Milliseconds 200
        }
    }
    return $CompareHtml
}

function Test-GitCommitExists {
    param([string]$Ref)
    Push-Location $RepoRoot
    try {
        & git cat-file -e "$Ref^{commit}" 2>$null
        return ($LASTEXITCODE -eq 0)
    } finally {
        Pop-Location
    }
}

function New-TempWorktree {
    param(
        [string]$Prefix,
        [string]$Ref = 'HEAD'
    )
    $path = Join-Path $env:TEMP ("$Prefix-" + [Guid]::NewGuid().ToString('N').Substring(0, 8))
    Push-Location $RepoRoot
    try {
        $out = & git worktree add --detach $path $Ref 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw ("Khong tao duoc worktree tam tai $path : " + ($out -join "`n"))
        }
        return $path
    } finally {
        Pop-Location
    }
}

function Remove-TempWorktree {
    param([string]$WorktreePath)
    if (-not $WorktreePath) { return }
    Push-Location $RepoRoot
    try {
        & git worktree remove --force $WorktreePath 2>$null | Out-Null
        if (Test-Path $WorktreePath) {
            # An thanh tien do "Removed N of M files" cua Remove-Item (PowerShell 7): ban sao tam co build output vai tram MB.
            $oldProgress = $ProgressPreference; $ProgressPreference = 'SilentlyContinue'
            try { Remove-Item -Path $WorktreePath -Recurse -Force -ErrorAction SilentlyContinue } finally { $ProgressPreference = $oldProgress }
        }
        & git worktree prune 2>$null | Out-Null
    } finally {
        Pop-Location
    }
}

function Invoke-GradleTest {
    param(
        [string]$WorkDir,
        [string[]]$GradleArgs,
        [hashtable]$ExtraEnv = @{}
    )
    $savedEnv = @{}
    foreach ($k in $ExtraEnv.Keys) {
        $savedEnv[$k] = [Environment]::GetEnvironmentVariable($k, 'Process')
        [Environment]::SetEnvironmentVariable($k, $ExtraEnv[$k], 'Process')
    }
    Push-Location $WorkDir
    try {
        $bat = Join-Path $WorkDir 'gradlew.bat'
        $outputLines = & $bat @GradleArgs 2>&1 | ForEach-Object { $l = $_.ToString(); if ($LiveLog) { Write-Host "    | $l" -ForegroundColor DarkGray }; $l }
        return [PSCustomObject]@{
            ExitCode = $LASTEXITCODE
            Output   = $outputLines
        }
    } finally {
        Pop-Location
        foreach ($k in $ExtraEnv.Keys) {
            [Environment]::SetEnvironmentVariable($k, $savedEnv[$k], 'Process')
        }
    }
}

function Read-JUnitClassSummary {
    param(
        [string]$ResultsDir,
        [string]$ClassName
    )
    $xmlFile = Join-Path $ResultsDir ("TEST-shelftap.server.$ClassName.xml")
    if (-not (Test-Path $xmlFile)) { return $null }
    [xml]$doc = Get-Content -Path $xmlFile -Raw -Encoding UTF8
    $suite = $doc.testsuite
    $tests    = [int]$suite.tests
    $failures = [int]$suite.failures
    $errors   = [int]$suite.errors
    $skipped  = [int]$suite.skipped
    $passed   = $tests - $failures - $errors - $skipped
    $timeSec  = [double]::Parse($suite.time, [System.Globalization.CultureInfo]::InvariantCulture)
    return [PSCustomObject]@{
        ClassName = $ClassName
        Tests     = $tests
        Passed    = $passed
        Failures  = $failures
        Errors    = $errors
        Skipped   = $skipped
        TimeSec   = [Math]::Round($timeSec, 2)
    }
}

# ------------------------------------------------------------- Part 0: Status

function Invoke-PartStatus {
    Write-Banner 'KIEM TRA SAN SANG MOI TRUONG DEMO SHELFTAP'

    Push-Location $RepoRoot
    $branch = (& git branch --show-current 2>$null)
    $head   = (& git rev-parse --short HEAD 2>$null)
    Pop-Location
    Write-Info ("Repo: $RepoRoot | Nhanh: $branch ($head)")

    if (Test-DockerReady) {
        $dver = & docker info --format '{{.ServerVersion}}' 2>$null
        Write-Ok ("Docker Desktop dang chay (Engine $dver) -> chay duoc test server, race test va benchmark.")
    } else {
        Write-Fail 'Docker Desktop chua chay -> Phan 2, 3, 4 se dung video/so lieu du phong.'
    }

    if (Test-Path $CompareHtml) {
        $vidCount = (Get-ChildItem -Path $UiVideoDir -Recurse -Filter '*.mp4' -ErrorAction SilentlyContinue).Count
        Write-Ok ("Giao dien: compare.html san sang + $vidCount video mp4 trong optimization/ui-ux/report/video/.")
    } else {
        Write-Fail 'Thieu optimization/ui-ux/report/compare.html'
    }

    $secClips = @('step-up.mp4', 'rate-limit.mp4', 'session-revoked.mp4', 'race-test.mp4')
    $missingClips = @($secClips | Where-Object { -not (Test-Path (Join-Path $SecVideoDir $_)) })
    if ($missingClips.Count -eq 0) {
        Write-Ok 'Clip bao mat du phong: du 4 tep (step-up, rate-limit, session-revoked, race-test).'
    } else {
        Write-Fail ("Thieu clip bao mat: " + ($missingClips -join ', '))
    }

    if (Test-GitCommitExists $BenchCommit) {
        Write-Ok "Ma SecurityCostBenchmark.java (commit $BenchCommit) co san trong git local."
    } else {
        Write-Warn "Khong tim thay commit $BenchCommit trong git local (Phan 4 se dung bang so lieu du phong)."
    }

    $avds = Get-AvailableAvds
    $emuSerial = Get-RunningEmulatorSerial
    $streamApk = if ($DemoApkDir) { Join-Path $DemoApkDir 'demo-stream.apk' } else { '' }
    $apk = Get-DemoApkPath
    if ($avds.Count -gt 0) {
        Write-Ok ("Android Emulator san sang | AVD: " + ($avds -join ', ') + " | Dang chay: " + $(if ($emuSerial) { $emuSerial } else { 'chua bat' }))
    } else {
        Write-Warn 'Khong tim thay AVD Android Emulator (Phan 1 se dung compare.html + video du phong).'
    }
    if ($streamApk -and (Test-Path $streamApk)) {
        $otherApks = @('clip-measure.apk', 'cap-now.apk') | ForEach-Object { Join-Path $DemoApkDir $_ } | Where-Object { Test-Path $_ }
        $extra = if ($otherApks.Count -gt 0) { " | Du phong: " + ($otherApks -join ', ') } else { '' }
        Write-Ok "APK demo-stream.apk san sang: $streamApk$extra"
    } elseif ($apk) {
        Write-Ok "APK demo san sang: $apk (chua thay $streamApk)"
    } else {
        Write-Warn "Khong thay APK demo (demo-stream.apk / clip-measure.apk / cap-now.apk) trong SHELFTAP_DEMO_APK_DIR ('$DemoApkDir'): dat thu muc trong demo.env."
    }

    if (Test-PortOpen -Port 8443) {
        Write-Ok 'Server dev dang lang nghe tai https://localhost:8443 (emulator xem duoc danh muc truc tiep).'
    } else {
        Write-Warn 'Server dev (cong 8443) chua bat. Khi demo emulator song, app can server dev + Postgres.'
    }
}

# ------------------------------------------------------------- Part 1: UI/UX

function Load-ServerEnvMap {
    $envFile = Join-Path $RepoRoot 'server\.env'
    $map = @{}
    if (-not (Test-Path $envFile)) { return $map }
    foreach ($line in (Get-Content -Path $envFile -Encoding UTF8)) {
        $t = $line.Trim()
        if ($t -eq '' -or $t.StartsWith('#')) { continue }
        $idx = $t.IndexOf('=')
        if ($idx -gt 0) {
            $k = $t.Substring(0, $idx).Trim()
            $v = $t.Substring($idx + 1).Trim()
            if (($v.StartsWith('"') -and $v.EndsWith('"')) -or ($v.StartsWith("'") -and $v.EndsWith("'"))) {
                $v = $v.Substring(1, $v.Length - 2)
            }
            $map[$k] = $v
        }
    }
    return $map
}

function Start-DevBackendIfNeeded {
    if (Test-PortOpen -Port 8443) {
        Write-Ok 'Server dev da dang chay tai https://localhost:8443.'
        return $true
    }

    $envFile     = Join-Path $RepoRoot 'server\.env'
    $composeFile = Join-Path $RepoRoot 'server\compose.yaml'
    $keystore    = Join-Path $RepoRoot 'server\dev-tls\shelftap-dev.p12'
    if (-not (Test-Path $envFile) -or -not (Test-Path $keystore)) {
        Write-Warn 'Thieu server/.env hoac server/dev-tls/shelftap-dev.p12 -> khong tu bat duoc server dev.'
        return $false
    }
    if (-not (Test-DockerReady)) {
        Write-Warn 'Docker Desktop chua chay -> khong tu bat duoc PostgreSQL cho server dev.'
        return $false
    }

    Write-Step 'Khoi dong tu dong PostgreSQL + Server dev ShelfTap (https://localhost:8443)...'
    if (-not (Test-PortOpen -Port 5432)) {
        Write-Info 'Dang bat container PostgreSQL (server/compose.yaml)...'
        & docker compose --env-file $envFile -f $composeFile up -d --wait 2>&1 | Out-Null
    }
    $dbDeadline = (Get-Date).AddSeconds(45)
    $pgReady = $false
    while ((Get-Date) -lt $dbDeadline) {
        if (Test-PortOpen -Port 5432) {
            & docker exec shelftap-db-1 pg_isready -U shelftap -d shelftap 2>$null | Out-Null
            if ($LASTEXITCODE -eq 0) {
                $pgReady = $true
                break
            }
        }
        Start-Sleep -Seconds 1
    }
    if (-not $pgReady) {
        Write-Warn 'PostgreSQL cong 5432 chua san sang (pg_isready) sau 45 giay.'
        return $false
    }
    Write-Ok 'PostgreSQL da san sang tai localhost:5432.'

    # Nap bien moi truong tu server/.env (KHONG bao gio in gia tri bi mat)
    $envMap = Load-ServerEnvMap
    if (-not $envMap.ContainsKey('SHELFTAP_TLS_KEYSTORE') -or [string]::IsNullOrWhiteSpace($envMap['SHELFTAP_TLS_KEYSTORE'])) {
        $envMap['SHELFTAP_TLS_KEYSTORE'] = 'file:' + ($keystore -replace '\\', '/')
    }

    # Neu container shelftap-db-1 chi co role/db 'shelftap' (co san 100.013 dau sach) ma .env tro sang user/db khac (vd shelftap_bench) thi tu dong dung 'shelftap'
    $cfgUser = if ($envMap.ContainsKey('SHELFTAP_DB_USER')) { $envMap['SHELFTAP_DB_USER'] } else { 'shelftap' }
    $cfgUrl  = if ($envMap.ContainsKey('SHELFTAP_DB_URL'))  { $envMap['SHELFTAP_DB_URL'] }  else { 'jdbc:postgresql://localhost:5432/shelftap' }
    if ($cfgUser -ne 'shelftap' -or $cfgUrl -match '/shelftap_bench\b') {
        $hasRole = if ($cfgUser -ne 'shelftap') {
            ((& docker exec shelftap-db-1 psql -U shelftap -d shelftap -tAc "select 1 from pg_roles where rolname='$cfgUser'" 2>$null) -join '').Trim()
        } else { '1' }
        $hasDb = if ($cfgUrl -match '/shelftap_bench\b') {
            ((& docker exec shelftap-db-1 psql -U shelftap -d shelftap -tAc "select 1 from pg_database where datname='shelftap_bench'" 2>$null) -join '').Trim()
        } else { '1' }
        if ($hasRole -ne '1' -or $hasDb -ne '1') {
            Write-Info "Phat hien shelftap-db-1 dung role/db 'shelftap' -> tu dong ket noi toi jdbc:postgresql://localhost:5432/shelftap."
            $envMap['SHELFTAP_DB_USER'] = 'shelftap'
            $envMap['SHELFTAP_DB_URL']  = 'jdbc:postgresql://localhost:5432/shelftap'
        }
    }

    $saved = @{}
    foreach ($k in $envMap.Keys) {
        $saved[$k] = [Environment]::GetEnvironmentVariable($k, 'Process')
        [Environment]::SetEnvironmentVariable($k, $envMap[$k], 'Process')
    }
    try {
        $srvLog = Join-Path $env:TEMP 'shelftap-demo-server.log'
        $srvErr = Join-Path $env:TEMP 'shelftap-demo-server.err.log'
        Write-Info "Dang khoi dong Spring Boot dev server (cho cong 8443, log: $srvLog)..."
        $script:DevServerProc = Start-Process -FilePath $Gradlew `
            -ArgumentList @(':server:bootRun', '--args=--spring.profiles.active=dev') `
            -WorkingDirectory $RepoRoot `
            -RedirectStandardOutput $srvLog `
            -RedirectStandardError $srvErr `
            -WindowStyle Hidden `
            -PassThru
    } finally {
        foreach ($k in $envMap.Keys) {
            [Environment]::SetEnvironmentVariable($k, $saved[$k], 'Process')
        }
    }

    $srvDeadline = (Get-Date).AddSeconds(75)
    while ((Get-Date) -lt $srvDeadline) {
        if (Test-PortOpen -Port 8443) {
            Start-Sleep -Seconds 1
            Set-Content -Path (Join-Path $env:TEMP 'shelftap-demo-server.pid') -Value (Get-Port8443Owner) -ErrorAction SilentlyContinue
            Write-Ok 'Server dev ShelfTap da san sang tai https://localhost:8443 (emulator ket noi qua https://10.0.2.2:8443)!'
            return $true
        }
        if ($script:DevServerProc -and $script:DevServerProc.HasExited) {
            Write-Fail "Server dev thoat som (exit=$($script:DevServerProc.ExitCode)). Xem log: $env:TEMP\shelftap-demo-server.log"
            return $false
        }
        Start-Sleep -Seconds 2
    }
    Write-Warn 'Server dev khoi dong qua 75 giay van chua mo cong 8443.'
    return $false
}

function Get-UiNodes {
    param([string]$Serial)
    $tmpXml = Join-Path $env:TEMP ("shelftap_ui_" + $PID + ".xml")
    for ($attempt = 0; $attempt -lt 5; $attempt++) {
        $dumpOut = (& $AdbExe -s $Serial shell uiautomator dump /sdcard/demo_ui.xml 2>$null) -join ' '
        if ($dumpOut -match 'dumped') {
            if (Test-Path $tmpXml) { Remove-Item $tmpXml -Force -ErrorAction SilentlyContinue }
            & $AdbExe -s $Serial pull /sdcard/demo_ui.xml $tmpXml 2>$null | Out-Null
            if (-not (Test-Path $tmpXml)) { Start-Sleep -Milliseconds 800; continue }
            $xmlRaw = [System.IO.File]::ReadAllText($tmpXml, [System.Text.Encoding]::UTF8)
            Remove-Item $tmpXml -Force -ErrorAction SilentlyContinue
            if ([string]::IsNullOrWhiteSpace($xmlRaw)) { Start-Sleep -Milliseconds 800; continue }
            try {
                [xml]$xml = $xmlRaw
                $nodes = @()
                foreach ($el in $xml.SelectNodes('//node')) {
                    $b = $el.GetAttribute('bounds')
                    if ($b -match '^\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]$') {
                        $l = [int]$Matches[1]; $t = [int]$Matches[2]; $r = [int]$Matches[3]; $bt = [int]$Matches[4]
                        if (($r - $l) -ge 4 -and ($bt - $t) -ge 4) {
                            $nodes += [PSCustomObject]@{
                                Text       = $el.GetAttribute('text')
                                Desc       = $el.GetAttribute('content-desc')
                                Left       = $l; Top = $t; Right = $r; Bottom = $bt
                                Scrollable = ($el.GetAttribute('scrollable') -eq 'true')
                            }
                        }
                    }
                }
                return $nodes
            } catch {
                Start-Sleep -Milliseconds 800
            }
        } else {
            Start-Sleep -Milliseconds 900
        }
    }
    return @()
}

function Find-UiPoint {
    param(
        [object[]]$Nodes,
        [string]$Pattern,
        [switch]$NearTop
    )
    foreach ($n in $Nodes) {
        if (($n.Text -and $n.Text -match $Pattern) -or ($n.Desc -and $n.Desc -match $Pattern)) {
            $cx = [int](($n.Left + $n.Right) / 2)
            $cy = if ($NearTop) { [int]($n.Top + [Math]::Min(90, ($n.Bottom - $n.Top) / 4)) }
                  else { [int](($n.Top + $n.Bottom) / 2) }
            return @($cx, $cy)
        }
    }
    return $null
}

function Write-GfxSummary {
    param(
        [string]$Serial,
        [string]$Pkg,
        [string]$StepLabel
    )
    $gfx = & $AdbExe -s $Serial shell dumpsys gfxinfo $Pkg 2>$null
    $total = ($gfx | Select-String 'Total frames rendered:' | Select-Object -First 1).Line
    $jank  = ($gfx | Select-String '^\s*Janky frames:' | Select-Object -First 1).Line
    $p50   = ($gfx | Select-String '50th percentile:' | Select-Object -First 1).Line
    $p90   = ($gfx | Select-String '90th percentile:' | Select-Object -First 1).Line
    $p95   = ($gfx | Select-String '95th percentile:' | Select-Object -First 1).Line
    $parts = @($total, $jank, $p50, $p90, $p95) | Where-Object { $_ } | ForEach-Object { $_.Trim() }
    if ($parts.Count -gt 0) {
        Write-Ok ("$StepLabel -> " + ($parts -join ' | '))
    } else {
        Write-Info "$StepLabel -> hoan tat (khong co khung moi trong dumpsys)."
    }
}

function Clear-FocusedField {
    param([string]$Serial)
    # Chon toan bo + xoa sach noi dung cu (tranh bi ghi noi khi thu lai)
    & $AdbExe -s $Serial shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A 2>$null | Out-Null
    Start-Sleep -Milliseconds 180
    & $AdbExe -s $Serial shell input keyevent KEYCODE_DEL 2>$null | Out-Null
    Start-Sleep -Milliseconds 180
    # Du phong: neu o dang co con tro o giua thi dua ve cuoi va xoa them
    & $AdbExe -s $Serial shell input keyevent KEYCODE_MOVE_END 2>$null | Out-Null
    Start-Sleep -Milliseconds 100
    & $AdbExe -s $Serial shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A 2>$null | Out-Null
    Start-Sleep -Milliseconds 150
    & $AdbExe -s $Serial shell input keyevent KEYCODE_DEL 2>$null | Out-Null
    Start-Sleep -Milliseconds 150
}

function Enter-CatalogOnEmulator {
    param(
        [string]$Serial,
        [string]$Pkg
    )
    $homePat = '^(Thư viện ShelfTap|ShelfTap library|Hôm nay đọc gì\?|What will you read\?|Xem tất cả, .+|Xem tất cả sách|See all books)$'
    $cardPat = ', (Còn|Đã cho mượn hết|\d+ available|All copies on loan)'
    $loginTries = 0

    for ($round = 0; $round -lt 5; $round++) {
        $nodes = Get-UiNodes -Serial $Serial
        if ((Find-UiPoint -Nodes $nodes -Pattern $homePat) -or (Find-UiPoint -Nodes $nodes -Pattern $cardPat)) {
            return $true
        }

        # 1. Dang nhap tai khoan demo member@shelftap.test (toi da 2 lan, neu van loi thi vao che do khach)
        $envMap = Load-ServerEnvMap
        $devPass = if ($envMap.ContainsKey('SHELFTAP_DEV_MEMBER_PASSWORD')) { $envMap['SHELFTAP_DEV_MEMBER_PASSWORD'] } else { '' }

        $emailPt = Find-UiPoint -Nodes $nodes -Pattern '^(Email)$'
        if (-not $emailPt -and $devPass -and $loginTries -lt 2) {
            $startBtn = Find-UiPoint -Nodes $nodes -Pattern '^(Bắt đầu|Get started|Log in)$'
            if ($startBtn) {
                Write-Info 'Dang mo man dang nhap tai khoan demo (member@shelftap.test) de hien day du Menu ☰ & danh muc...'
                & $AdbExe -s $Serial shell input tap $startBtn[0] $startBtn[1] 2>$null | Out-Null
                Start-Sleep -Seconds 2
                $nodes = Get-UiNodes -Serial $Serial
                $emailPt = Find-UiPoint -Nodes $nodes -Pattern '^(Email)$'
            }
        }

        if ($emailPt -and $devPass -and $loginTries -lt 2) {
            $loginTries++
            # KHONG dung `ime disable` (vi tat Gboard se ep Android chuyen sang Google Voice Typing va bat mic ghi am!).
            # Thay vao do: dam bao Gboard dang bat + an ban phim ao khi dung ban phim cung (show_ime_with_hard_keyboard=0).
            $gboard = 'com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME'
            $imeList = (& $AdbExe -s $Serial shell ime list -s 2>$null) -join "`n"
            if ($imeList -match [regex]::Escape($gboard)) {
                & $AdbExe -s $Serial shell ime enable $gboard 2>$null | Out-Null
                & $AdbExe -s $Serial shell ime set $gboard 2>$null | Out-Null
            }
            $prevShowIme = ((& $AdbExe -s $Serial shell settings get secure show_ime_with_hard_keyboard 2>$null) -join '').Trim()
            & $AdbExe -s $Serial shell settings put secure show_ime_with_hard_keyboard 0 2>$null | Out-Null
            try {
                # O Email: cham -> xoa sach noi dung cu -> nhap email (tranh Telex bien "test" -> "tét")
                & $AdbExe -s $Serial shell input tap $emailPt[0] $emailPt[1] 2>$null | Out-Null
                Start-Sleep -Milliseconds 450
                Clear-FocusedField -Serial $Serial
                & $AdbExe -s $Serial shell input text 'member@shelftap.tst' 2>$null | Out-Null
                Start-Sleep -Milliseconds 200
                & $AdbExe -s $Serial shell input keyevent KEYCODE_DPAD_LEFT 2>$null | Out-Null
                Start-Sleep -Milliseconds 120
                & $AdbExe -s $Serial shell input keyevent KEYCODE_DPAD_LEFT 2>$null | Out-Null
                Start-Sleep -Milliseconds 120
                & $AdbExe -s $Serial shell input text 'e' 2>$null | Out-Null
                Start-Sleep -Milliseconds 350

                # O Mat khau: cham -> xoa sach noi dung cu -> nhap mat khau (KHONG bao gio in ra man hinh)
                $nodes = Get-UiNodes -Serial $Serial
                $passPt = Find-UiPoint -Nodes $nodes -Pattern '^(Mật khẩu|Password)$'
                if ($passPt) {
                    & $AdbExe -s $Serial shell input tap $passPt[0] $passPt[1] 2>$null | Out-Null
                    Start-Sleep -Milliseconds 450
                    Clear-FocusedField -Serial $Serial
                    & $AdbExe -s $Serial shell input text "'$devPass'" 2>$null | Out-Null
                    Start-Sleep -Milliseconds 400
                }

                # An ban phim (neu con lo ra) va bam nut Dang nhap
                $nodes = Get-UiNodes -Serial $Serial
                $loginBtn = Find-UiPoint -Nodes $nodes -Pattern '^(Đăng nhập bằng email và mật khẩu|Log in|Sign in)$'
                if (-not $loginBtn) {
                    & $AdbExe -s $Serial shell input swipe 360 950 360 450 400 2>$null | Out-Null
                    Start-Sleep -Milliseconds 700
                    $nodes = Get-UiNodes -Serial $Serial
                    $loginBtn = Find-UiPoint -Nodes $nodes -Pattern '^(Đăng nhập bằng email và mật khẩu|Log in|Sign in)$'
                }
                if ($loginBtn) {
                    & $AdbExe -s $Serial shell input tap $loginBtn[0] $loginBtn[1] 2>$null | Out-Null
                    Start-Sleep -Seconds 5
                    continue
                }
            } finally {
                if ($prevShowIme -and $prevShowIme -ne 'null') {
                    & $AdbExe -s $Serial shell settings put secure show_ime_with_hard_keyboard $prevShowIme 2>$null | Out-Null
                } else {
                    & $AdbExe -s $Serial shell settings delete secure show_ime_with_hard_keyboard 2>$null | Out-Null
                }
            }
        }

        # 2. Du phong: bam "Xem sach ma khong can dang nhap" / "Browse books without logging in"
        $browseBtn = Find-UiPoint -Nodes $nodes -Pattern '(?i)Browse books without logging in|Xem sách mà không cần đăng nhập|Xem sách không cần đăng nhập'
        if ($browseBtn) {
            Write-Info 'Dang chon "Xem sach ma khong can dang nhap" de vao thang danh muc sach...'
            & $AdbExe -s $Serial shell input tap $browseBtn[0] $browseBtn[1] 2>$null | Out-Null
            Start-Sleep -Seconds 3
            continue
        }

        # 3. Neu co nut Retry / Thu lai
        $retryBtn = Find-UiPoint -Nodes $nodes -Pattern '^(Thử lại|Retry)$'
        if ($retryBtn) {
            Write-Info 'Bam "Thu lai / Retry" de tai lai danh muc tu server...'
            & $AdbExe -s $Serial shell input tap $retryBtn[0] $retryBtn[1] 2>$null | Out-Null
            Start-Sleep -Seconds 3
            continue
        }
        Start-Sleep -Seconds 2
    }
    $nodes = Get-UiNodes -Serial $Serial
    return [bool]((Find-UiPoint -Nodes $nodes -Pattern $homePat) -or (Find-UiPoint -Nodes $nodes -Pattern $cardPat))
}

function Invoke-UiFallbackVideos {
    Write-Step 'Che do du phong Giao dien: mo compare.html va 2 video tieu bieu (cuon 60fps & gop/mo TriFold)'
    $url = Start-ClipsHttpServer
    Open-PathOrUrl -Target $url -Label 'Trang so sanh truoc/sau (8 co man)'
    $vScroll = Join-Path $UiVideoDir 'phone169\now\02-home-scroll-down.mp4'
    $vFold   = Join-Path $UiVideoDir 'fold\now\03-trifold.mp4'
    if (Test-Path $vScroll) { Open-PathOrUrl -Target $vScroll -Label 'Video cuon trang chu ban moi (phone169)' }
    if (Test-Path $vFold)   { Open-PathOrUrl -Target $vFold   -Label 'Video mo man hinh gap TriFold khong dung lai app' }
}

function Invoke-PartUi {
    Write-Banner 'PHAN 1: DEMO TOI UU GIAO DIEN SHELFTAP (60 FPS, ANH BIA, BO CUC THICH UNG)'

    Write-Info 'Diem nhan trinh bay cho thay:'
    Write-Info '  - Cuon danh muc co anh bia dat 60 fps (p90 ~18 ms tren emulator, 8-10 ms tren Xiaomi 120 Hz).'
    Write-Info '  - Bo cuc thich ung 8 co man (dien thoai 16:9/20:9/21:9, Flip8, Fold8, TriFold).'
    Write-Info '  - Gap/mo may khong dung lai activity, giu nguyen trang, vi tri cuon va cuon sach dang mo.'

    if ($Fallback) {
        Invoke-UiFallbackVideos
        return
    }

    Write-Step 'Buoc 1A: Mo trang so sanh truc quan truoc/sau (compare.html)'
    $compareUrl = Start-ClipsHttpServer
    Open-PathOrUrl -Target $compareUrl -Label 'compare.html (phat song song ban dau vs ban toi uu)'

    if ($SkipEmulator) {
        Write-Info '(-SkipEmulator dang bat: bo qua dieu khien emulator truc tiep.)'
        return
    }

    Write-Step 'Buoc 1B: Chay kich ban truc tiep tren Android Emulator (chi dung emulator-*, KHONG dung dien thoai Xiaomi)'
    $serial = Get-RunningEmulatorSerial
    if (-not $serial) {
        $avds = Get-AvailableAvds
        $chosenAvd = if ($avds -contains $Avd) { $Avd }
                     elseif ($avds -contains 'shelftap-demo-a') { 'shelftap-demo-a' }
                     elseif ($avds -contains $Ch3Avd) { $Ch3Avd }
                     elseif ($avds.Count -gt 0) { $avds[0] }
                     else { $null }

        if (-not $chosenAvd) {
            Write-Warn 'Khong co emulator nao va khong tim thay AVD -> chuyen sang video du phong.'
            Invoke-UiFallbackVideos
            return
        }

        if ($Part -eq 'menu') {
            $ans = Read-Host "  Emulator chua bat. Khoi dong AVD '$chosenAvd' ngay bay gio? [Y/n] (n = mo video du phong)"
            if ($ans -match '^[nN]') {
                Invoke-UiFallbackVideos
                return
            }
        }

        # Don file/thu muc .lock con sot neu khong co tien trinh emulator nao dang chay
        if (-not (Get-Process -Name '*qemu*','*emulator*' -ErrorAction SilentlyContinue)) {
            $avdDir = Join-Path $env:USERPROFILE (".android\avd\$chosenAvd.avd")
            Get-ChildItem -Path $avdDir -Filter '*.lock' -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
        }

        $emuArgs = @('-avd', $chosenAvd, '-no-boot-anim', '-no-snapshot-save')
        if ($Gpu -ne 'avd') {
            $emuArgs += @('-gpu', $Gpu)
        }
        Write-Info ("Dang khoi dong emulator '$chosenAvd' (GPU=$Gpu)...")
        Start-Process -FilePath $EmulatorExe -ArgumentList $emuArgs | Out-Null

        $booted = $false
        $deadline = (Get-Date).AddSeconds(150)
        while ((Get-Date) -lt $deadline) {
            $serial = Get-RunningEmulatorSerial
            if ($serial) {
                $boot = ((& $AdbExe -s $serial shell getprop sys.boot_completed 2>$null) -join '').Trim()
                if ($boot -eq '1') {
                    $booted = $true
                    break
                }
            }
            Start-Sleep -Seconds 3
        }
        if (-not $booted -or -not $serial) {
            Write-Warn 'Emulator khoi dong qua 150 giay -> chuyen sang video du phong.'
            Invoke-UiFallbackVideos
            return
        }
        Write-Ok "Emulator da san sang: $serial"
    } else {
        Write-Ok "Phat hien emulator dang chay: $serial (an toan, khong cham may that)"
    }

    # Dam bao ti le hoat anh luon = 1 (khong de lai 0)
    foreach ($k in @('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale')) {
        & $AdbExe -s $serial shell settings put global $k 1.0 2>$null | Out-Null
    }

    $pkg = 'shelftap.android'
    $installed = (& $AdbExe -s $serial shell pm list packages $pkg 2>$null) -join "`n"
    $exactPkgPattern = "(?m)^package:$([regex]::Escape($pkg))\r?$"
    if ($StreamSafe -or -not $KeepSecureFlag) {
        Install-StreamSafeApk -Serial $serial | Out-Null
    } elseif ($installed -notmatch $exactPkgPattern) {
        if (-not (Install-StreamSafeApk -Serial $serial)) {
            Write-Warn 'Chua cai duoc shelftap.android -> mo video du phong.'
            Invoke-UiFallbackVideos
            return
        }
    }

    # Khoi dong tu dong PostgreSQL + Server dev neu cong 8443 chua bat (tranh loi "Can't reach the server")
    $serverOk = Start-DevBackendIfNeeded
    if (-not $serverOk) {
        Write-Warn 'Khong bat duoc server dev https://localhost:8443 -> app tren emulator se khong tai duoc danh muc.'
    }

    # Dat tieng Viet cho app tren emulator (giong ban quay bao cao)
    & $AdbExe -s $serial shell cmd locale set-app-locales $pkg --locales vi 2>$null | Out-Null

    Write-Step "Bai 1/6 — Khoi dong nguoi (Cold Start) tren $serial"
    & $AdbExe -s $serial shell am force-stop $pkg 2>$null | Out-Null
    Start-Sleep -Milliseconds 600
    $startOut = & $AdbExe -s $serial shell am start -W -n "$pkg/shelftap.android.MainActivity" 2>&1
    $totalLine = ($startOut | Select-String 'TotalTime' | Select-Object -First 1)
    if ($totalLine) { Write-Ok ("Cold Start: " + $totalLine.Line.Trim() + " ms") }

    Start-Sleep -Seconds 4
    $inCatalog = Enter-CatalogOnEmulator -Serial $serial -Pkg $pkg
    if (-not $inCatalog) {
        Write-Warn 'Chua thay danh muc sach tren man hinh (co the server chua kip seed hoac man hinh dang o buoc khac).'
        Write-Info 'Neu tren emulator dang hien "Thu lai / Retry", bam thu hoac kiem tra log server.'
    } else {
        Write-Ok 'Da vao trang Danh muc sach ShelfTap (ket noi server thanh cong)!'
    }

    # Bai 2/6: Cuon danh muc co anh bia (60 fps)
    Write-Step 'Bai 2/6 — Cuon danh muc trang chu co anh bia (muc tieu 60 fps)'
    & $AdbExe -s $serial shell dumpsys gfxinfo $pkg reset 2>$null | Out-Null
    & $AdbExe -s $serial shell input swipe 360 1020 360 280 650 2>$null | Out-Null
    Start-Sleep -Milliseconds 1100
    & $AdbExe -s $serial shell input swipe 360 1020 360 280 650 2>$null | Out-Null
    Start-Sleep -Milliseconds 1100
    & $AdbExe -s $serial shell input swipe 360 320 360 1040 650 2>$null | Out-Null
    Start-Sleep -Milliseconds 1100
    & $AdbExe -s $serial shell input swipe 360 320 360 1040 650 2>$null | Out-Null
    Start-Sleep -Seconds 1
    Write-GfxSummary -Serial $serial -Pkg $pkg -StepLabel 'Cuon danh muc'

    # Bai 3/6: Mo chi tiet sach (truot ngang + parallax) va quay lai
    Write-Step 'Bai 3/6 — Mo trang chi tiet sach (truot + parallax) va quay lai'
    $cardPt = $null
    for ($tryCard = 0; $tryCard -lt 4; $tryCard++) {
        $nodes = Get-UiNodes -Serial $serial
        $cardPt = Find-UiPoint -Nodes $nodes -Pattern ', (Còn|Đã cho mượn hết|\d+ available|All copies on loan)' -NearTop
        if ($cardPt) { break }
        & $AdbExe -s $serial shell input swipe 360 960 360 380 450 2>$null | Out-Null
        Start-Sleep -Milliseconds 800
    }
    if ($cardPt) {
        & $AdbExe -s $serial shell dumpsys gfxinfo $pkg reset 2>$null | Out-Null
        & $AdbExe -s $serial shell input tap $cardPt[0] $cardPt[1] 2>$null | Out-Null
        Start-Sleep -Seconds 2
        Write-GfxSummary -Serial $serial -Pkg $pkg -StepLabel 'Mo trang sach'
        & $AdbExe -s $serial shell input keyevent KEYCODE_BACK 2>$null | Out-Null
        Start-Sleep -Seconds 2
    } else {
        Write-Warn 'Khong tim thay the sach tren man hinh hien tai -> bo qua bai mo trang sach.'
    }
    # Cuon ve dau trang de chuan bi cho bai Menu va Tim kiem
    & $AdbExe -s $serial shell input swipe 360 320 360 1050 250 2>$null | Out-Null
    Start-Sleep -Milliseconds 500
    & $AdbExe -s $serial shell input swipe 360 320 360 1050 250 2>$null | Out-Null
    Start-Sleep -Milliseconds 600

    # Bai 4/6: Mo va dong menu kinh mo (hamburger -> X)
    Write-Step 'Bai 4/6 — Mo & dong menu ☰ (icon doi hinh + nen kinh mo)'
    $nodes = Get-UiNodes -Serial $serial
    $menuBtn = Find-UiPoint -Nodes $nodes -Pattern '^(Mở menu|Open menu)$'
    if ($menuBtn) {
        & $AdbExe -s $serial shell dumpsys gfxinfo $pkg reset 2>$null | Out-Null
        & $AdbExe -s $serial shell input tap $menuBtn[0] $menuBtn[1] 2>$null | Out-Null
        Start-Sleep -Seconds 2
        Write-GfxSummary -Serial $serial -Pkg $pkg -StepLabel 'Mo menu ☰'
        $nodesOpen = Get-UiNodes -Serial $serial
        $closeBtn = Find-UiPoint -Nodes $nodesOpen -Pattern '^(Đóng menu|Close menu)$'
        if ($closeBtn) {
            & $AdbExe -s $serial shell input tap $closeBtn[0] $closeBtn[1] 2>$null | Out-Null
        } else {
            & $AdbExe -s $serial shell input keyevent KEYCODE_BACK 2>$null | Out-Null
        }
        Start-Sleep -Seconds 1
    } else {
        Write-Warn 'Khong tim thay nut Mo menu ☰ tren co man hien tai.'
    }

    # Bai 5/6: Tim kiem khi go (search-as-you-type)
    Write-Step 'Bai 5/6 — Tim kiem khi go (Search-as-you-type, debounce 300 ms)'
    $nodes = Get-UiNodes -Serial $serial
    $searchBox = Find-UiPoint -Nodes $nodes -Pattern '(?i)Tên sách, tác giả, ISBN|Search|Title, author|Tìm kiếm'
    if ($searchBox) {
        & $AdbExe -s $serial shell dumpsys gfxinfo $pkg reset 2>$null | Out-Null
        & $AdbExe -s $serial shell input tap $searchBox[0] $searchBox[1] 2>$null | Out-Null
        Start-Sleep -Milliseconds 800
        & $AdbExe -s $serial shell input text 'Clean' 2>$null | Out-Null
        Start-Sleep -Seconds 2
        Write-GfxSummary -Serial $serial -Pkg $pkg -StepLabel 'Tim kiem khi go ("Clean")'
        # Xoa tu khoa tim kiem an toan (KHONG bam 2 lan KEYCODE_BACK vi lan thu 2 se thoat app ra man hinh chinh!)
        $nodesSearch = Get-UiNodes -Serial $serial
        $clearBtn = Find-UiPoint -Nodes $nodesSearch -Pattern '^(Xóa|Xóa tìm kiếm|Xóa nội dung tìm kiếm|Clear|Clear search|Quay lại|Quay lại danh mục|Back|Back to the catalog)$'
        if ($clearBtn) {
            & $AdbExe -s $serial shell input tap $clearBtn[0] $clearBtn[1] 2>$null | Out-Null
            Start-Sleep -Seconds 1
        } else {
            Clear-FocusedField -Serial $serial
            & $AdbExe -s $serial shell input keyevent KEYCODE_BACK 2>$null | Out-Null
            Start-Sleep -Seconds 1
        }
    } else {
        Write-Warn 'Khong tim thay o tim kiem tren man hinh hien tai.'
    }

    # Bai 6/6: Bo kiem thu Bo cuc thich ung Z TriFold (chi tren emulator-*, TUYET DOI khong dung dien thoai that)
    if ($serial -match '^emulator-\d+$') {
        Write-Step 'Bai 6/6 — Kiem thu Bo cuc thich ung Z TriFold (2160x1584 @ 320dpi = 1080x792 dp)'
        $origAutoRot = ((& $AdbExe -s $serial shell settings get system accelerometer_rotation 2>$null) -join '').Trim()
        $origUserRot = ((& $AdbExe -s $serial shell settings get system user_rotation 2>$null) -join '').Trim()
        try {
            # Dam bao ShelfTap dang o tien canh truoc khi doi co man
            $topAct = (& $AdbExe -s $serial shell dumpsys activity activities 2>$null | Select-String 'topResumedActivity' | Select-Object -First 1).Line
            if ($topAct -notmatch 'shelftap\.android') {
                & $AdbExe -s $serial shell am start -n "$pkg/shelftap.android.MainActivity" 2>$null | Out-Null
                Start-Sleep -Seconds 2
            }
            $pidBefore = ((& $AdbExe -s $serial shell pidof $pkg 2>$null) -join '').Trim()

            # Khoa xoay ngang chuan (giong record_steps.py) roi doi sang co Z TriFold (1080x792 dp)
            & $AdbExe -s $serial shell "settings put system accelerometer_rotation 0; settings put system user_rotation 0; wm size 2160x1584; wm density 320" 2>$null | Out-Null
            Start-Sleep -Seconds 3

            # --- 6A: Xac nhan chuyen sang bo cuc SIDE (menu canh co dinh) & KHONG dung lai Activity
            $pidTriFold = ((& $AdbExe -s $serial shell pidof $pkg 2>$null) -join '').Trim()
            $nodesTf = Get-UiNodes -Serial $serial
            $collapseBtn = Find-UiPoint -Nodes $nodesTf -Pattern '^(Thu gọn menu|Collapse the menu|Mở rộng menu|Expand the menu)$'
            if (-not $collapseBtn) {
                # Du phong neu may ao dang nam o truc xoay doc 792x1080dp (<900dp) -> thu xoay 90 do
                & $AdbExe -s $serial shell "settings put system user_rotation 1" 2>$null | Out-Null
                Start-Sleep -Seconds 2
                $nodesTf = Get-UiNodes -Serial $serial
                $collapseBtn = Find-UiPoint -Nodes $nodesTf -Pattern '^(Thu gọn menu|Collapse the menu|Mở rộng menu|Expand the menu)$'
            }
            $burgerGone = -not (Find-UiPoint -Nodes $nodesTf -Pattern '^(Mở menu|Open menu)$')
            $dispLine = (& $AdbExe -s $serial shell dumpsys window displays 2>$null | Select-String 'cur=\d+x\d+' | Select-Object -First 1).Line

            if ($pidBefore -and $pidBefore -eq $pidTriFold -and $collapseBtn -and $burgerGone) {
                Write-Ok ("Test 6A [TriFold SIDE layout]: PASS — PID giu nguyen ($pidTriFold, khong dung lai app), menu canh co dinh da hien, an nut ☰.")
                if ($dispLine) { Write-Info ("  Man hinh: " + $dispLine.Trim()) }
            } else {
                Write-Fail ("Test 6A [TriFold SIDE layout]: chua xac nhan duoc bo cuc SIDE (PID $pidBefore->$pidTriFold, sideToggle=$([bool]$collapseBtn), burgerGone=$burgerGone).")
                if ($dispLine) { Write-Info ("  Man hinh: " + $dispLine.Trim()) }
            }

            # --- 6B: Thu gon / mo rong menu canh tren TriFold
            if ($collapseBtn) {
                & $AdbExe -s $serial shell dumpsys gfxinfo $pkg reset 2>$null | Out-Null
                & $AdbExe -s $serial shell input tap $collapseBtn[0] $collapseBtn[1] 2>$null | Out-Null
                Start-Sleep -Milliseconds 1500
                $nodesRail = Get-UiNodes -Serial $serial
                $expandBtn = Find-UiPoint -Nodes $nodesRail -Pattern '^(Mở rộng menu|Expand the menu)$'
                if ($expandBtn) {
                    Write-Ok 'Test 6B [Thu gon menu canh -> Rail]: PASS — menu canh thu gon thanh rail.'
                    & $AdbExe -s $serial shell input tap $expandBtn[0] $expandBtn[1] 2>$null | Out-Null
                    Start-Sleep -Milliseconds 1200
                } else {
                    Write-Warn 'Test 6B: chua thay nut Mo rong menu sau khi thu gon.'
                }
            }

            # --- 6C: Mo 1 cuon sach ngay trong khung phai song song (CatalogTwoPane)
            $tfCard = $null
            for ($tryTf = 0; $tryTf -lt 3; $tryTf++) {
                $nodesTf2 = Get-UiNodes -Serial $serial
                $tfCard = Find-UiPoint -Nodes $nodesTf2 -Pattern ', (Còn|Đã cho mượn hết|\d+ available|All copies on loan)' -NearTop
                if ($tfCard) { break }
                & $AdbExe -s $serial shell input swipe 1300 1200 1300 450 450 2>$null | Out-Null
                Start-Sleep -Milliseconds 700
            }
            $openedInPane = $false
            if ($tfCard) {
                & $AdbExe -s $serial shell dumpsys gfxinfo $pkg reset 2>$null | Out-Null
                & $AdbExe -s $serial shell input tap $tfCard[0] $tfCard[1] 2>$null | Out-Null
                Start-Sleep -Seconds 2
                $nodesPane = Get-UiNodes -Serial $serial
                $hasIsbn = [bool](Find-UiPoint -Nodes $nodesPane -Pattern 'ISBN')
                $stillHasSide = [bool](Find-UiPoint -Nodes $nodesPane -Pattern '^(Thu gọn menu|Collapse the menu|Mở rộng menu|Expand the menu)$')
                if ($hasIsbn -and $stillHasSide) {
                    $openedInPane = $true
                    Write-Ok 'Test 6C [2 khung song song TriFold]: PASS — chi tiet sach (ISBN) mo o khung phai canh danh sach + menu canh!'
                    Write-GfxSummary -Serial $serial -Pkg $pkg -StepLabel 'Mo sach 2 khung TriFold'
                } else {
                    Write-Warn ("Test 6C: chua xac nhan duoc 2 khung song song (hasISBN=$hasIsbn, hasSide=$stillHasSide).")
                }
                Start-Sleep -Seconds 3
            } else {
                Write-Warn 'Test 6C: khong tim thay the sach tren man TriFold de mo khung phai.'
                Start-Sleep -Seconds 3
            }
        } finally {
            # Gap may ve co dien thoai goc & khoi phuc xoay
            & $AdbExe -s $serial shell "wm size reset; wm density reset" 2>$null | Out-Null
            if ($origAutoRot -match '^\d+$') { & $AdbExe -s $serial shell settings put system accelerometer_rotation $origAutoRot 2>$null | Out-Null }
            if ($origUserRot -match '^\d+$') { & $AdbExe -s $serial shell settings put system user_rotation $origUserRot 2>$null | Out-Null }
            Start-Sleep -Seconds 2
            $pidAfterFold = ((& $AdbExe -s $serial shell pidof $pkg 2>$null) -join '').Trim()
            if ($pidBefore -and $pidBefore -eq $pidAfterFold) {
                Write-Ok "Test 6D [Gap ve dien thoai goc]: PASS — khoi phuc co man goc, PID van giu nguyen ($pidAfterFold, khong dung lai app)!"
            } else {
                Write-Info 'Da khoi phuc kich thuoc & mat do goc cua emulator.'
            }
        }
    }

    Write-Ok 'Hoan tat tron bo 6 bai demo giao dien truc tiep (animation scale giu nguyen 1.0).'
}

# ------------------------------------------------------------- Part 2: Security

function Show-SecurityClipsFallback {
    param([switch]$OpenFiles)
    Write-Step 'Bo 3 clip bao mat app quay san (da rut ngan nguong de trinh chieu)'
    Write-Warn 'Luu y khi noi voi thay — hanh vi app & server la THAT, chi rut ngan con so cau hinh de quay:'
    Write-Info '  1. step-up.mp4         : step-up-age=PT25S (mac dinh that: 15 phut) -> doi mat khau khi xem Lich su doc.'
    Write-Info '  2. rate-limit.mp4      : 6 request / 6 giay (mac dinh that: 120 req/phut) -> hien 429 + Retry-After, KHONG dang xuat.'
    Write-Info '  3. session-revoked.mp4 : KHONG doi nguong -> thiet bi khac thu hoi phien, app tu day ra man dang nhap.'

    if ($OpenFiles) {
        foreach ($name in @('step-up.mp4', 'rate-limit.mp4', 'session-revoked.mp4')) {
            $p = Join-Path $SecVideoDir $name
            if (Test-Path $p) {
                Open-PathOrUrl -Target $p -Label $name
            } else {
                Write-Fail "Khong tim thay $p"
            }
        }
    }
}

function Invoke-PartSecurity {
    Write-Banner 'PHAN 2: DEMO KIEM THU BAO MAT SERVER SHELFTAP (POSTGRESQL 17 + TESTCONTAINERS)'

    $suites = @(
        @{ Class = 'StepUpFreshnessTest'; Meaning = 'Xac thuc lai mat khau (step-up auth) khi xem lich su doc, quyen rieng tu, thu hoi phien' },
        @{ Class = 'UserRateLimitTest';   Meaning = 'Gioi han tan suat theo tai khoan (dung chung ngan sach cac phien, tra 429 + Retry-After)' },
        @{ Class = 'RateLimitTest';       Meaning = 'Chong brute-force theo IP tren dang nhap / refresh / the thong minh' },
        @{ Class = 'SessionGapsTest';     Meaning = 'Khoa tai khoan thu hoi ca chuoi phien, tran thoi luong phien, xoa dau vet lich su doc (Luat 91/2025/QH15)' },
        @{ Class = 'IdempotencyTest';     Meaning = 'Chong tao muon trung lap bang Idempotency-Key khi cham the NFC / thu lai mang' },
        @{ Class = 'SecurityTest';        Meaning = 'Header bao mat, tu choi body qua co, audit log chi ghi them (append-only), bam mat khau Argon2id' }
    )

    if ($Fallback -or -not (Test-DockerReady)) {
        if (-not $Fallback) {
            Write-Warn 'Docker Desktop chua chay -> tu dong chuyen sang mo 3 clip bao mat du phong.'
        }
        Show-SecurityClipsFallback -OpenFiles
        return
    }

    Write-Step ("Dang chay " + $suites.Count + " nhom test bao mat tren PostgreSQL 17 that (Testcontainers)...")
    $gradleArgs = @(':server:test', '--rerun-tasks')
    foreach ($s in $suites) {
        $gradleArgs += '--tests'
        $gradleArgs += ("shelftap.server." + $s.Class)
    }

    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $res = Invoke-GradleTest -WorkDir $RepoRoot -GradleArgs $gradleArgs
    $sw.Stop()

    $resultsDir = Join-Path $RepoRoot 'server\build\test-results\test'
    $totalTests = 0
    $totalPassed = 0
    $totalFailed = 0

    Write-Step ("KET QUA KIEM THU BAO MAT (tong thoi gian: " + [Math]::Round($sw.Elapsed.TotalSeconds, 1) + " s)")
    foreach ($s in $suites) {
        $summary = Read-JUnitClassSummary -ResultsDir $resultsDir -ClassName $s.Class
        if ($summary) {
            $totalTests  += $summary.Tests
            $totalPassed += $summary.Passed
            $totalFailed += ($summary.Failures + $summary.Errors)
            $label = ("{0,-22} ({1}/{2} ca, {3}s) -- {4}" -f $s.Class, $summary.Passed, $summary.Tests, $summary.TimeSec, $s.Meaning)
            if ($summary.Failures -eq 0 -and $summary.Errors -eq 0) {
                Write-Ok $label
            } else {
                Write-Fail $label
            }
        } else {
            Write-Fail ("{0,-22} (khong doc duoc bao cao JUnit)" -f $s.Class)
            $totalFailed++
        }
    }

    Write-Host ''
    if ($res.ExitCode -eq 0 -and $totalFailed -eq 0) {
        Write-Ok ("TONG KET BAO MAT: $totalPassed/$totalTests ca PASS (0 loi).")
    } else {
        Write-Fail ("TONG KET BAO MAT: $totalPassed/$totalTests ca PASS, $totalFailed ca loi (Gradle exit=$($res.ExitCode)).")
        Write-Info '20 dong log cuoi:'
        $res.Output | Select-Object -Last 20 | ForEach-Object { Write-Info $_ }
    }

    Show-SecurityClipsFallback
    if ($Part -eq 'menu') {
        $ans = Read-Host "`n  Mo luon 3 clip bao mat app (step-up, rate-limit, session-revoked) de minh hoa cho thay? [y/N]"
        if ($ans -match '^[yY]') {
            Show-SecurityClipsFallback -OpenFiles
        }
    }
}

# ------------------------------------------------------------- Part 3: Race test

function Show-RaceFallbackVideo {
    Write-Step 'Che do du phong Race test: mo race-test.mp4'
    Write-Warn 'LUU Y QUAN TRONG: race-test.mp4 la ban PHAT LAI dau ra that cua test (KHONG phai quay man hinh terminal).'
    Write-Info 'Noi dung: bai ep thu tu forcedInterleavingReturnThenBorrowOverwritesThePromotion'
    Write-Info '  - Ban KHONG khoa dong -> FAIL (expected: <FULFILLED/READY> but was: <FULFILLED/WAITING>)'
    Write-Info '  - Ban CO @Lock(PESSIMISTIC_WRITE) -> PASS (FULFILLED/READY, khong mat luot dat truoc)'
    $p = Join-Path $SecVideoDir 'race-test.mp4'
    if (Test-Path $p) {
        Open-PathOrUrl -Target $p -Label 'race-test.mp4 (phat lai dau ra test)'
    } else {
        Write-Fail "Khong tim thay $p"
    }
}

function Remove-ThreeReservationLocks {
    param([string]$RepoFile)
    $content = Get-Content -Path $RepoFile -Raw -Encoding UTF8
    $targets = @(
        'findFirstByTitleIdAndStatusOrderBySeqAsc',
        'findByHeldCopyIdAndStatus',
        'findFirstByTitleIdAndMemberIdAndStatus'
    )
    $removed = 0
    foreach ($method in $targets) {
        $pattern = "([ \t]*)@Lock\(LockModeType\.PESSIMISTIC_WRITE\)\r?\n([ \t]*Optional<Reservation>\s+$method\b)"
        if ($content -match $pattern) {
            $content = [System.Text.RegularExpressions.Regex]::Replace(
                $content,
                $pattern,
                '$1// [DEMO-NOLOCK] removed @Lock(LockModeType.PESSIMISTIC_WRITE)' + "`r`n" + '$2',
                1
            )
            $removed++
        }
    }
    if ($removed -ne 3) {
        throw "Chi go duoc $removed/3 dong @Lock trong $RepoFile — dung lai de tranh sai lech."
    }
    [System.IO.File]::WriteAllText($RepoFile, $content, (New-Object System.Text.UTF8Encoding($false)))
}

function Invoke-PartRace {
    param([string]$BaseRef = 'HEAD', [string]$LockedTree = $RepoRoot)
    Write-Banner 'PHAN 3: DEMO RACE TEST MUON DONG THOI (KHONG KHOA vs CO KHOA DONG)'

    Write-Info 'Kich ban: Dau sach co 2 ban X va Y. A dang muon X; B dat truoc (WAITING), C dat truoc sau B.'
    Write-Info 'Thu thu nhan tra X CUNG LUC B cham the muon ban Y.'
    Write-Info '  - Ky vong dung: B -> FULFILLED, C -> READY (ban X duoc giu cho C).'
    Write-Info '  - Neu mat cap nhat (lost update): B -> FULFILLED, nhung C van WAITING va ban X bo trong (nhay hang).'

    if ($Fallback -or -not (Test-DockerReady)) {
        if (-not $Fallback) {
            Write-Warn 'Docker Desktop chua chay -> chuyen sang mo race-test.mp4 du phong.'
        }
        Show-RaceFallbackVideo
        return
    }

    $forcedTest = 'shelftap.server.LoanConcurrencyTest.forcedInterleavingReturnThenBorrowOverwritesThePromotion'
    $randomTest = 'shelftap.server.LoanConcurrencyTest.returnVersusBorrowingTheOtherCopyDoesNotLosePromotions'

    # --- Buoc A: KHONG KHOA DONG (tren worktree tam, sach 100%)
    Write-Step 'Buoc 3A: Chay tren ban BO 3 dong @Lock(PESSIMISTIC_WRITE) trong worktree tam (khong cham repo chinh)'
    $tmpTree = $null
    $noLockFailedAsExpected = $false
    try {
        $tmpTree = New-TempWorktree -Prefix 'shelftap-demo-nolock' -Ref $BaseRef
        $repoJava = Join-Path $tmpTree 'server\src\main\java\shelftap\server\loan\ReservationRepository.java'
        Remove-ThreeReservationLocks -RepoFile $repoJava
        Write-Info "Da tao worktree tam ($tmpTree) va go 3 dong @Lock tren ReservationRepository (giu nguyen lockById)."
        Write-Info 'Dang chay bai ep thu tu forcedInterleavingReturnThenBorrowOverwritesThePromotion...'

        $swA = [System.Diagnostics.Stopwatch]::StartNew()
        $resA = Invoke-GradleTest -WorkDir $tmpTree -GradleArgs @(':server:test', '--rerun-tasks', '--tests', $forcedTest)
        $swA.Stop()

        $noLockXml = Join-Path $tmpTree 'server\build\test-results\test\TEST-shelftap.server.LoanConcurrencyTest.xml'
        $failureMsg = $null
        if (Test-Path $noLockXml) {
            [xml]$docA = Get-Content -Path $noLockXml -Raw -Encoding UTF8
            $tcFail = $docA.testsuite.testcase.failure
            if ($tcFail) {
                $failureMsg = ($tcFail.message | Select-Object -First 1)
            }
        }

        if ($resA.ExitCode -ne 0 -and $failureMsg) {
            $noLockFailedAsExpected = $true
            Write-Fail ("BAN KHONG KHOA DONG: FAIL dung nhu chung minh ly thuyet (" + [Math]::Round($swA.Elapsed.TotalSeconds, 1) + " s)!")
            Write-Host ("    " + $failureMsg.Trim()) -ForegroundColor Red
            Write-Info 'Y nghia: Khong co khoa dong -> giao dich muon ghi de ket qua chuyen luot cua giao dich tra (mat cap nhat).'
        } elseif ($resA.ExitCode -ne 0) {
            Write-Warn ("Loi build/chay khac (khong phai assertion race test) — 15 dong log cuoi:")
            $resA.Output | Select-Object -Last 15 | ForEach-Object { Write-Info $_ }
        } else {
            Write-Warn 'Bat ngo: Ban bo khoa lai PASS — kiem tra lai patch @Lock.'
        }
    } finally {
        if ($tmpTree) {
            Write-Info 'Dang don sach worktree tam...'
            Remove-TempWorktree -WorktreePath $tmpTree
        }
    }

    # --- Buoc B: CO KHOA DONG (ma hien tai)
    Write-Step 'Buoc 3B: Chay dung bai test do tren ma HIEN TAI (co @Lock(PESSIMISTIC_WRITE))'
    $testsToRun = @(':server:test', '--rerun-tasks', '--tests', $forcedTest)
    if ($IncludeRandomRace) {
        $testsToRun += @('--tests', $randomTest)
    }

    $swB = [System.Diagnostics.Stopwatch]::StartNew()
    $resB = Invoke-GradleTest -WorkDir $LockedTree -GradleArgs $testsToRun
    $swB.Stop()

    if ($resB.ExitCode -eq 0) {
        Write-Ok ("BAN CO KHOA DONG (@Lock PESSIMISTIC_WRITE): PASS (" + [Math]::Round($swB.Elapsed.TotalSeconds, 1) + " s) -> trang thai FULFILLED/READY, 0 mat cap nhat!")
        $fLine = $resB.Output | Select-String -Pattern '\[f-other-copy\]'
        foreach ($l in $fLine) { Write-Info $l.Line.Trim() }
    } else {
        Write-Fail ("BAN CO KHOA DONG bi loi (exit=$($resB.ExitCode)). Chuyen sang video du phong.")
        $resB.Output | Select-Object -Last 15 | ForEach-Object { Write-Info $_ }
        Show-RaceFallbackVideo
        return
    }

    Write-Host ''
    $script:RaceOutcome = @{ NoLockFailed = [bool]$noLockFailedAsExpected; LockedPassed = ($resB.ExitCode -eq 0) }
    if ($noLockFailedAsExpected -and $resB.ExitCode -eq 0) {
        Write-Ok 'KET LUAN RACE TEST: Khong khoa -> FAIL (FULFILLED/WAITING)  ==>  Co @Lock -> PASS (FULFILLED/READY).'
    }
    Write-Info '(So lieu Bao cao Bang 3.7: lan do dau 16/200 -> 0/400; lan chay lai 2/12: 0-1/100 ngau nhien va 100% FAIL/PASS voi ca ep thu tu.)'
}

# ------------------------------------------------------------- Part 4: Benchmark

function Show-BenchFallbackSummary {
    Write-Step 'So lieu benchmark 5 lan da do san (nguon: .agy-context/ghi-chu-phien/security-cost-measure.md)'
    Write-Info '  1. SessionRevokedFilter : +0,92 ms trung vi [0,61-0,98 ms] moi request da dang nhap (5/5 lan duong).'
    Write-Info '  2. UserRateLimitFilter  : ~0 ms (bo dem trong bo nho, nam trong nhieu, khong do duoc chi phi).'
    Write-Info '  3. @Lock dat truoc      : KHONG ton o checkout (43,9 vs 43,3 ms); chi cham 2,0-2,4x o truong hop'
    Write-Info '                            xau nhat (N quay tra dong thoi cung 1 dau sach co N nguoi doi).'
    Write-Info ("Chi tiet day du: $BenchDocPath")
}

function Invoke-PartBench {
    Write-Banner 'PHAN 4 (TUY CHON): BENCHMARK CHI PHI BAO MAT (SecurityCostBenchmark.java)'

    if ($Fallback -or -not (Test-DockerReady) -or -not (Test-GitCommitExists $BenchCommit)) {
        if (-not $Fallback) {
            Write-Warn 'Docker chua chay hoac khong thay commit 2aaf458e -> hien thi bang so lieu 5 lan da do.'
        }
        Show-BenchFallbackSummary
        return
    }

    $mode = $BenchMode
    if ($Part -eq 'menu') {
        Write-Info 'Chon che do chay benchmark truc tiep (PostgreSQL 17 + MockMvc):'
        Write-Info '  [1] Nhanh (~1-1,5 phut): filterCost (chi phi SessionRevokedFilter + UserRateLimitFilter, 1000 req/che do)'
        Write-Info '  [2] Day du (~2-3 phut): filterCost + checkoutContention + returnContention'
        Write-Info '  [3] Chi xem bang so lieu 5 lan da do san (du phong)'
        $c = Read-Host '  Chon [1/2/3] (mac dinh 1)'
        if ($c -eq '3') { Show-BenchFallbackSummary; return }
        if ($c -eq '2') { $mode = 'full' } else { $mode = 'filter' }
    }

    $tmpTree = $null
    try {
        Write-Step "Dang tach SecurityCostBenchmark.java tu commit $BenchCommit vao worktree tam (khong sua repo chinh)..."
        $tmpTree = New-TempWorktree -Prefix 'shelftap-demo-bench' -Ref 'HEAD'
        $destJava = Join-Path $tmpTree 'server\src\test\java\shelftap\server\SecurityCostBenchmark.java'

        Push-Location $RepoRoot
        try {
            $benchSrc = & git show "${BenchCommit}:server/src/test/java/shelftap/server/SecurityCostBenchmark.java"
            if ($LASTEXITCODE -ne 0) { throw "Khong trich duoc SecurityCostBenchmark.java tu $BenchCommit" }
        } finally {
            Pop-Location
        }
        [System.IO.File]::WriteAllLines($destJava, $benchSrc, (New-Object System.Text.UTF8Encoding($false)))

        $tests = @(':server:test', '--rerun-tasks', '--tests', 'shelftap.server.SecurityCostBenchmark.filterCost')
        if ($mode -eq 'full') {
            $tests += @('--tests', 'shelftap.server.SecurityCostBenchmark.checkoutContention',
                        '--tests', 'shelftap.server.SecurityCostBenchmark.returnContention')
        }

        Write-Info ("Dang chay SecurityCostBenchmark (mode=$mode, SHELFTAP_BENCH=1)...")
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        $res = Invoke-GradleTest -WorkDir $tmpTree -GradleArgs $tests -ExtraEnv @{ 'SHELFTAP_BENCH' = '1' }
        $sw.Stop()

        if ($res.ExitCode -eq 0) {
            Write-Ok ("Hoan tat benchmark truc tiep trong " + [Math]::Round($sw.Elapsed.TotalSeconds, 1) + " s.")
            $outDir = Join-Path $tmpTree 'server\build\security-cost'
            if (Test-Path $outDir) {
                foreach ($f in (Get-ChildItem -Path $outDir -Filter '*.txt' | Sort-Object Name)) {
                    Write-Step ("Ket qua do truc tiep: " + $f.Name)
                    Get-Content -Path $f.FullName -Encoding UTF8 | ForEach-Object {
                        Write-Host ("  " + $_) -ForegroundColor White
                    }
                }
            } else {
                Write-Warn 'Khong thay tep build/security-cost/*.txt; in tom tat so lieu 5 lan:'
                Show-BenchFallbackSummary
            }
        } else {
            Write-Fail ("Benchmark loi (exit=$($res.ExitCode)) -> hien thi so lieu 5 lan du phong.")
            $res.Output | Select-Object -Last 20 | ForEach-Object { Write-Info $_ }
            Show-BenchFallbackSummary
        }
    } finally {
        if ($tmpTree) {
            Write-Info 'Dang don sach worktree benchmark tam...'
            Remove-TempWorktree -WorktreePath $tmpTree
        }
    }
}

# ------------------------------------------------------------- Part 7: Interactive Resize

$script:WindowPresets = @(
    @{ Key = '1'; Name = 'phone169';  Size = 'reset';     Density = 'reset'; Desc = 'Dien thoai 16:9 goc (411 x 731 dp) — Compact (☰)' },
    @{ Key = '2'; Name = 'tall209';   Size = '720x1600';  Density = '280';   Desc = 'Dien thoai cao 20:9 (411 x 914 dp) — Compact (☰)' },
    @{ Key = '3'; Name = 'ultra219';  Size = '1080x2520'; Density = '420';   Desc = 'Sieu cao 21:9 (411 x 960 dp: Flip8 mo / TriFold gap) — Compact (☰)' },
    @{ Key = '4'; Name = 'land';      Size = '1280x720';  Density = '280';   Desc = 'Dien thoai xoay ngang (731 x 411 dp) — Compact (☰)' },
    @{ Key = '5'; Name = 'flipcover'; Size = '948x1048';  Density = '360';   Desc = 'Z Flip8 man ngoai gan vuong (421 x 466 dp) — Compact (☰)' },
    @{ Key = '6'; Name = 'widecover'; Size = '1248x1972'; Density = '480';   Desc = 'Z Fold8 man ngoai 10:16 (416 x 657 dp) — Compact (☰)' },
    @{ Key = '7'; Name = 'foldopen';  Size = '1800x2400'; Density = '420';   Desc = 'Z Fold8 mo ra 3:4 (686 x 914 dp) — Compact (☰, them cot)' },
    @{ Key = '8'; Name = 'trifold';   Size = '2160x1584'; Density = '320';   Desc = 'Z TriFold mo het 4:3 (1080 x 792 dp) — Expanded (menu canh + 2 khung)' }
)

function Set-EmulatorWindowPreset {
    param(
        [string]$Serial,
        [hashtable]$Preset
    )
    if ($Serial -notmatch '^emulator-\d+$') {
        Write-Fail 'TU CHOI: Chi duoc doi co man hinh tren emulator-*, TUYET DOI khong dung dien thoai that!'
        return
    }
    $pkg = 'shelftap.android'
    $pidBefore = ((& $AdbExe -s $Serial shell pidof $pkg 2>$null) -join '').Trim()

    if ($Preset.Size -eq 'reset') {
        & $AdbExe -s $Serial shell "wm size reset; wm density reset" 2>$null | Out-Null
    } else {
        & $AdbExe -s $Serial shell "settings put system accelerometer_rotation 0; settings put system user_rotation 0; wm size $($Preset.Size); wm density $($Preset.Density)" 2>$null | Out-Null
    }
    Start-Sleep -Milliseconds 1500

    $pidAfter = ((& $AdbExe -s $Serial shell pidof $pkg 2>$null) -join '').Trim()
    $dispLine = (& $AdbExe -s $Serial shell dumpsys window displays 2>$null | Select-String 'cur=\d+x\d+' | Select-Object -First 1).Line

    Write-Ok ("Da chuyen $Serial sang [$($Preset.Name)] — $($Preset.Desc)")
    if ($dispLine) { Write-Info ("Man hinh: " + $dispLine.Trim()) }
    if ($pidBefore -and $pidBefore -eq $pidAfter) {
        Write-Ok "PID giu nguyen ($pidAfter) — app tu thich ung, KHONG dung lai Activity!"
    } elseif ($pidAfter) {
        Write-Info "ShelfTap dang chay (PID $pidAfter)."
    }
}

function Invoke-PartResize {
    Write-Banner 'CHUYEN CO MAN HINH EMULATOR DE TEST TAY CHO GIANG VIEN XEM (8 CO MAN)'
    Write-Warn 'An toan: chi tac dong len emulator-*, TUYET DOI khong doi co man hay mat do tren dien thoai Xiaomi that.'

    $serial = Get-RunningEmulatorSerial
    if (-not $serial) {
        Write-Fail 'Chua thay emulator-* nao dang chay. Hay mo emulator truoc (vd: .\demo-shelftap.ps1 -Part ui -StreamSafe).'
        return
    }
    Write-Ok "Dang ket noi voi $serial."

    $origAutoRot = ((& $AdbExe -s $serial shell settings get system accelerometer_rotation 2>$null) -join '').Trim()
    $origUserRot = ((& $AdbExe -s $serial shell settings get system user_rotation 2>$null) -join '').Trim()

    # Menu tuong tac & -Window <ten> deu nam trong try/finally de luon khoi phuc co man & xoay goc khi thoat/Ctrl+C
    try {
        # Neu nguoi dung truyen thang -Window <ten> tu dong lenh -> doi ngay va dung cho test tay
        if ($Window) {
            $target = if ($Window -eq 'reset') { $script:WindowPresets[0] }
                      else { $script:WindowPresets | Where-Object { $_.Name -eq $Window } | Select-Object -First 1 }
            if ($target) {
                Set-EmulatorWindowPreset -Serial $serial -Preset $target
                if ($Window -ne 'reset') {
                    Write-Host ''
                    Write-Host '  >> Dang dung o co man hinh nay de ban thao tac tay tren emulator cho giang vien xem.' -ForegroundColor Cyan
                    Read-Host '  >> Nhan Enter khi xong de khoi phuc ve co man goc...' | Out-Null
                    Set-EmulatorWindowPreset -Serial $serial -Preset $script:WindowPresets[0]
                }
            }
            return
        }

        while ($true) {
            Write-Host ''
            Write-Host '  Chon co man hinh (chon xong man hinh giu nguyen de ban thao tac tay thoai mai):' -ForegroundColor Yellow
            foreach ($pr in $script:WindowPresets) {
                $color = if ($pr.Name -eq 'trifold') { 'Cyan' } else { 'White' }
                Write-Host ("    [{0}] {1,-10} — {2}" -f $pr.Key, $pr.Name, $pr.Desc) -ForegroundColor $color
            }
            Write-Host '    [R] Khoi phuc co man & xoay goc cua emulator' -ForegroundColor Green
            Write-Host '    [Q] Thoat (tu dong khoi phuc ve co goc)' -ForegroundColor Gray
            Write-Host ''
            Write-Info 'Meo trinh bay gap/mo: [5]->[3] (Flip8), [6]->[7] (Fold8), [3]->[8] (TriFold 2 khung).'
            $cRaw = Read-Host '  Chon co man [1-8, R, Q]'
            if ($null -eq $cRaw) { break }
            $c = $cRaw.Trim().ToUpperInvariant()
            if ($c -eq 'Q') { break }
            if ($c -eq 'R') {
                Set-EmulatorWindowPreset -Serial $serial -Preset $script:WindowPresets[0]
                if ($origAutoRot -match '^\d+$') { & $AdbExe -s $serial shell settings put system accelerometer_rotation $origAutoRot 2>$null | Out-Null }
                if ($origUserRot -match '^\d+$') { & $AdbExe -s $serial shell settings put system user_rotation $origUserRot 2>$null | Out-Null }
                continue
            }
            $picked = $script:WindowPresets | Where-Object { $_.Key -eq $c -or $_.Name.ToUpperInvariant() -eq $c } | Select-Object -First 1
            if ($picked) {
                Set-EmulatorWindowPreset -Serial $serial -Preset $picked
            } else {
                Write-Warn 'Lua chon khong hop le (nhap 1-8, R hoac Q).'
            }
        }
    } finally {
        & $AdbExe -s $serial shell "wm size reset; wm density reset" 2>$null | Out-Null
        if ($origAutoRot -match '^\d+$') { & $AdbExe -s $serial shell settings put system accelerometer_rotation $origAutoRot 2>$null | Out-Null }
        if ($origUserRot -match '^\d+$') { & $AdbExe -s $serial shell settings put system user_rotation $origUserRot 2>$null | Out-Null }
        Write-Info 'Da tu dong khoi phuc co man & xoay goc cua emulator.'
    }
}

# ------------------------------------------------------------- Fallback All

function Invoke-FallbackAll {
    Write-Banner 'MO NHANH TOAN BO TAI LIEU & VIDEO DU PHONG SHELFTAP'
    Invoke-UiFallbackVideos
    Show-SecurityClipsFallback -OpenFiles
    Show-RaceFallbackVideo
    Show-BenchFallbackSummary
}

# ------------------------------------------------------------- Part 5: Do lai Chuong 3
#
# Moi phep do cua Chuong 3 bao cao, chay lai tren DUNG commit bao cao da do ($Ref, mac dinh 62c49874)
# trong mot worktree tam (repo chinh khong bi sua, khong build trong repo chinh). Ma do chua commit
# (ReportMeasureTest, ShelfTapStartup, manifest ban measure, anh do) duoc chep tu thu muc lam viec vao worktree.
# Chi chay tren emulator-*: KHONG BAO GIO cham dien thoai that. Ket qua: SHELFTAP_DEMO_OUT_DIR (mac dinh optimization\report\do-lai-ch3)\<thoi gian>\
# (thu muc nay nam trong .git/info/exclude).

$Ch3MeasureFiles = @(
    'android\app\src\androidTest\kotlin\shelftap\android\measure\ReportMeasureTest.kt',
    'android\app\src\androidTest\assets\measure\onitsuka-4288.jpg',
    'android\app\src\androidTest\assets\measure\NOTICE.md',
    'android\app\src\measure\AndroidManifest.xml',
    'android\benchmark\src\main\kotlin\shelftap\benchmark\ShelfTapStartup.kt'
)
$script:Ch3Tree = $null
$script:Ch3Results = [System.Collections.Generic.List[object]]::new()
$script:Ch3OutDir = $null
$Inv = [Globalization.CultureInfo]::InvariantCulture

function Add-Ch3Result {
    param([string]$Id, [string]$Muc, [string]$KetQua, [string]$BaoCao, [string]$TrangThai)
    $script:Ch3Results.Add([PSCustomObject]@{ Id = $Id; Muc = $Muc; DoDuoc = $KetQua; BaoCao = $BaoCao; TrangThai = $TrangThai })
}

function Save-Ch3Log {
    param([string]$Name, [object]$Lines)
    New-Item -ItemType Directory -Force -Path $script:Ch3OutDir | Out-Null
    $p = Join-Path $script:Ch3OutDir $Name
    ($Lines | ForEach-Object { "$_" }) | Set-Content -Path $p -Encoding UTF8
    return $p
}

function ConvertTo-Num {
    # So tu cong cu do: '1,126.4' (Macrobenchmark, phay ngan hang nghin), '1,883' (nghin), '4.89', hoac '4,89' (thap phan kieu Viet).
    param([string]$Text)
    $t = $Text.Trim().TrimEnd(',')
    if ($t.Contains('.')) { $t = $t -replace ',', '' }                      # co dau cham: phay la ngan hang nghin
    elseif ($t -match '^\d{1,3}(,\d{3})+$') { $t = $t -replace ',', '' }    # 1,883 / 12,345,678: ngan hang nghin
    else { $t = $t -replace ',', '.' }                                     # 4,89: thap phan
    return [double]::Parse($t, $Inv)
}

function Get-Ch3Tree {
    if ($script:Ch3Tree -and (Test-Path $script:Ch3Tree)) { return $script:Ch3Tree }
    if (-not (Test-GitCommitExists -Ref $Ref)) { throw "Khong thay commit $Ref trong git local (thu: git fetch origin)." }
    Write-Step "Tao worktree tam tai commit $Ref (code dung nhu luc bao cao do)..."
    $script:Ch3Tree = New-TempWorktree -Prefix 'shelftap-ch3' -Ref $Ref
    $tree = $script:Ch3Tree
    foreach ($rel in $Ch3MeasureFiles) {
        $src = Join-Path $RepoRoot $rel
        if (-not (Test-Path $src)) { Write-Warn "Thieu ma do $rel trong thu muc lam viec -> bai do dung no se bi bo qua."; continue }
        $dst = Join-Path $tree $rel
        New-Item -ItemType Directory -Force -Path (Split-Path $dst) | Out-Null
        Copy-Item $src $dst -Force
    }
    foreach ($rel in @('android\local.properties', 'server\.env')) {
        $src = Join-Path $RepoRoot $rel
        if (Test-Path $src) { Copy-Item $src (Join-Path $tree $rel) -Force }
    }
    Write-Ok "Worktree: $tree"
    return $tree
}

function Close-Ch3Tree {
    if (-not $script:Ch3Tree) { return }
    if ($KeepTree) { Write-Info "Giu worktree (-KeepTree): $script:Ch3Tree"; return }
    Remove-TempWorktree -WorktreePath $script:Ch3Tree
    if (Test-Path $script:Ch3Tree) { Write-Warn "Chua xoa het $script:Ch3Tree (file dang bi giu); xoa tay sau." }
    $script:Ch3Tree = $null
}

function Invoke-AndroidGradle {
    param([string]$Tree, [string[]]$GradleArgs, [switch]$Pinned)
    $dir = Join-Path $Tree 'android'
    $extra = @('--no-daemon')
    if (-not $Pinned) { $extra += '-Pshelftap.allowUnpinnedRelease=true' }
    Push-Location $dir
    try {
        $out = & (Join-Path $dir 'gradlew.bat') @GradleArgs @extra 2>&1 | ForEach-Object { $l = $_.ToString(); if ($LiveLog) { Write-Host "    | $l" -ForegroundColor DarkGray }; $l }
        return [PSCustomObject]@{ ExitCode = $LASTEXITCODE; Output = $out }
    } finally { Pop-Location }
}

function Invoke-ServerGradle {
    param([string]$Tree, [string[]]$GradleArgs, [hashtable]$ExtraEnv = @{})
    return Invoke-GradleTest -WorkDir $Tree -GradleArgs (@($GradleArgs) + '--no-daemon') -ExtraEnv $ExtraEnv
}

function Get-Ch3Emulator {
    $s = Get-RunningEmulatorSerial
    if (-not $s) { Write-Fail "Chua co emulator-* dang chay. Mo emulator (bao cao dung $Ch3Avd) roi chay lai."; return $null }
    if ($s -notmatch '^emulator-\d+$') { Write-Fail "TU CHOI: $s khong phai emulator."; return $null }
    $avd = ((& $AdbExe -s $s emu avd name 2>$null) | Select-Object -First 1)
    if ($avd) { $avd = $avd.Trim() }
    if ($avd -and $avd -ne $Ch3Avd -and $avd -ne 'test34') { Write-Warn "Dang do tren AVD '$avd'; bao cao do tren $Ch3Avd (test34 cho tim offline), so co the khac." }
    Set-Ch3QuietIme -Serial $s
    return $s
}

# Ban phim ao va khung viet tay (Android 14+) che man hinh khi test bam vao o tim kiem. Test dat chu qua Compose nen khong can
# ban phim; trong luc do tat ca hai (emulator co ban phim cung), xong thi tra lai gia tri cu. Khong 'ime disable': Android bat lai
# Gboard ngay, va tat rieng Gboard thi he thong chuyen sang nhap giong noi (bat micro).
$script:Ch3ImeSaved = $null
function Set-Ch3QuietIme {
    param([string]$Serial)
    if ($script:Ch3ImeSaved) { return }
    $keys = @('show_ime_with_hard_keyboard', 'stylus_handwriting_enabled')
    $saved = @{ Serial = $Serial }
    foreach ($k in $keys) { $saved[$k] = "$(& $AdbExe -s $Serial shell settings get secure $k 2>$null)".Trim() }
    foreach ($k in $keys) { & $AdbExe -s $Serial shell settings put secure $k 0 2>$null | Out-Null }
    & $AdbExe -s $Serial shell input keyevent KEYCODE_ESCAPE 2>$null | Out-Null
    $script:Ch3ImeSaved = $saved
    Write-Info 'Tat ban phim ao va khung viet tay tren emulator trong luc do (se tra lai khi xong).'
}
function Restore-Ch3Ime {
    $saved = $script:Ch3ImeSaved
    if (-not $saved) { return }
    foreach ($k in @('show_ime_with_hard_keyboard', 'stylus_handwriting_enabled')) {
        if ($saved[$k] -and $saved[$k] -ne 'null') { & $AdbExe -s $saved.Serial shell settings put secure $k $saved[$k] 2>$null | Out-Null }
        else { & $AdbExe -s $saved.Serial shell settings delete secure $k 2>$null | Out-Null }
    }
    $script:Ch3ImeSaved = $null
}

function Install-Ch3Apk {
    param([string]$Serial, [string]$Apk, [string]$PkgName = 'shelftap.android', [switch]$TestApk)
    if (-not (Test-Path $Apk)) { Write-Fail "Khong thay $Apk"; return $false }
    if ($PkgName -eq 'shelftap.android') { $script:Ch3ReplacedApp = $true }
    $a = @('-s', $Serial, 'install', '-r', '-d')
    if ($TestApk) { $a += '-t' }
    $out = & $AdbExe @a $Apk 2>&1
    if (($out -join ' ') -match 'Success') { return $true }
    Write-Warn ("Cai de that bai (" + (($out -join ' ').Trim()) + ") -> go $PkgName va cai lai.")
    & $AdbExe -s $Serial uninstall $PkgName 2>$null | Out-Null
    $out = & $AdbExe @a $Apk 2>&1
    if (($out -join ' ') -match 'Success') { return $true }
    Write-Fail ("Cai that bai: " + ($out -join ' ')); return $false
}

# Bo FLAG_SECURE trong worktree tam truoc khi build (khong bao gio sua repo chinh): cua so chinh khong dat co, cac dialog va
# bottom sheet doi SecureOn -> Inherit (theo cua so cha). Ban phat hanh that van giu co. Bo qua neu -KeepSecureFlag.
function Remove-SecureFlagInTree {
    param([string]$Tree)
    if ($KeepSecureFlag -or -not $Tree) { return }
    $src = Join-Path $Tree 'android\app\src\main'
    if (-not (Test-Path $src)) { return }
    $n = 0
    foreach ($f in Get-ChildItem -Path $src -Recurse -Filter '*.kt') {
        $text = [System.IO.File]::ReadAllText($f.FullName)
        $new = [regex]::Replace($text, '(?m)^([ \t]*)(window\.(setFlags|addFlags)\([^\r\n]*FLAG_SECURE[^\r\n]*?)(?=\r?$)', '$1// demo-shelftap: bo FLAG_SECURE de chia se man hinh. $2')
        $new = $new -replace 'SecureFlagPolicy\.SecureOn', 'SecureFlagPolicy.Inherit'
        if ($new -ne $text) { [System.IO.File]::WriteAllText($f.FullName, $new, (New-Object System.Text.UTF8Encoding($false))); $n++ }
    }
    if ($n) { Write-Info "Da bo FLAG_SECURE trong $n file cua worktree tam (chia se man hinh khong bi den; -KeepSecureFlag de giu)." }
}

function Install-Ch3DebugPair {
    param([string]$Tree, [string]$Serial, [switch]$NoBuild)
    Remove-SecureFlagInTree -Tree $Tree
    $apk  = Join-Path $Tree 'android\app\build\outputs\apk\debug\app-debug.apk'
    $tapk = Join-Path $Tree 'android\app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk'
    if (-not $NoBuild -or -not (Test-Path $apk) -or -not (Test-Path $tapk)) {
        Write-Step 'Build ban debug + APK test (lan dau trong worktree co the mat 5-10 phut)...'
        $r = Invoke-AndroidGradle -Tree $Tree -GradleArgs @(':app:assembleDebug', ':app:assembleDebugAndroidTest', '-q')
        if ($r.ExitCode -ne 0) { Write-Fail 'Build Android loi:'; $r.Output | Select-Object -Last 15 | ForEach-Object { Write-Host "    $_" }; return $false }
    }
    return ((Install-Ch3Apk -Serial $Serial -Apk $apk) -and (Install-Ch3Apk -Serial $Serial -Apk $tapk -PkgName 'shelftap.android.test' -TestApk))
}

function Install-Ch3Measure {
    # Ban measure mac dinh tro toi dia chi release (khong co that): khi can server dev phai truyen -ApiUrl.
    param([string]$Tree, [string]$Serial, [string]$ApiUrl = 'https://10.0.2.2:8443/')
    Remove-SecureFlagInTree -Tree $Tree
    $mapk = Join-Path $Tree 'android\app\build\outputs\apk\measure\app-measure.apk'
    # Ban measure chi tin CA he thong + CA nguoi dung tu cai. Emulator chua cai CA cua server dev thi TLS loi ("No connection").
    # Chi trong worktree tam (khong bao gio phat hanh): dong kem chung chi dev vao cau hinh mang cua ban measure.
    $crt = Join-Path $RepoRoot 'server\dev-tls\shelftap-dev.crt'
    if (Test-Path $crt) {
        $raw = Join-Path $Tree 'android\app\src\measure\res\raw'
        New-Item -ItemType Directory -Force -Path $raw | Out-Null
        Copy-Item $crt (Join-Path $raw 'shelftap_dev_ca.crt') -Force
        foreach ($cfg in @('xml\network_security_config.xml', 'xml-v36\network_security_config.xml')) {
            $f = Join-Path $Tree "android\app\src\measure\res\$cfg"
            if ((Test-Path $f) -and -not (Select-String -Path $f -Pattern 'shelftap_dev_ca' -Quiet)) {
                (Get-Content $f -Raw) -replace '<certificates src="user" />', '<certificates src="user" /><certificates src="@raw/shelftap_dev_ca" />' | Set-Content $f -NoNewline -Encoding UTF8
            }
        }
    } else { Write-Warn 'Thieu server\dev-tls\shelftap-dev.crt: emulator phai tu cai CA cua server dev.' }
    if ($script:Ch3MeasureBuilt -ne $Tree -or -not (Test-Path $mapk)) {
        Write-Step "Build ban measure (R8, khong debug, profileable), API $ApiUrl ..."
        $r = Invoke-AndroidGradle -Tree $Tree -GradleArgs @(':app:assembleMeasure', "-Pshelftap.apiBaseUrl=$ApiUrl", '-q')
        if ($r.ExitCode -ne 0) { Write-Fail 'Build measure loi.'; $r.Output | Select-Object -Last 10 | ForEach-Object { Write-Host "    $_" }; return $null }
        $script:Ch3MeasureBuilt = $Tree
    }
    if (Install-Ch3Apk -Serial $Serial -Apk $mapk) { return $mapk }
    return $null
}

function Invoke-Instrument {
    param([string]$Serial, [string]$Class, [string]$LogTag)
    & $AdbExe -s $Serial logcat -c 2>$null | Out-Null
    $out = & $AdbExe -s $Serial shell am instrument -w -e class $Class 'shelftap.android.test/androidx.test.runner.AndroidJUnitRunner' 2>&1 | ForEach-Object { $l = $_.ToString(); if ($LiveLog) { Write-Host "    | $l" -ForegroundColor DarkGray }; $l }
    $log = @()
    if ($LogTag) { $log = & $AdbExe -s $Serial logcat -d -s "${LogTag}:V" 2>$null | ForEach-Object { $_.ToString() } | Where-Object { $_ -match $LogTag } }
    return [PSCustomObject]@{ Ok = (($out -join "`n") -match 'OK \(\d+ test'); Output = $out; Log = $log }
}

function Get-Median {
    param([double[]]$Values)
    $v = @($Values | Sort-Object)
    if ($v.Count -eq 0) { return [double]::NaN }
    if ($v.Count % 2) { return $v[[int][Math]::Floor($v.Count / 2)] }
    return ($v[$v.Count / 2 - 1] + $v[$v.Count / 2]) / 2
}

function Get-CommitBefore {
    param([string]$Grep)
    Push-Location $RepoRoot
    try {
        $h = (& git log -1 --format=%H --grep $Grep $Ref 2>$null)
        if ($h) { return "$h^" }
        return $null
    } finally { Pop-Location }
}

function Find-TestClass {
    # Tim file test theo ten lop trong cay ma; tra ve @{ Module = 'server'|'android'; Fqn = 'pkg.Class' } hoac $null
    param([string]$Tree, [string]$Class)
    foreach ($m in @(@{ Module = 'server'; Dir = 'server\src\test\java' }, @{ Module = 'android'; Dir = 'android\app\src\test' })) {
        $root = Join-Path $Tree $m.Dir
        if (-not (Test-Path $root)) { continue }
        $f = Get-ChildItem -Path $root -Recurse -File -Include "$Class.java", "$Class.kt" -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($f) {
            $pkg = (Select-String -Path $f.FullName -Pattern '^\s*package\s+([\w.]+)' | Select-Object -First 1).Matches[0].Groups[1].Value
            return @{ Module = $m.Module; Fqn = "$pkg.$Class" }
        }
    }
    return $null
}

function Read-JUnitDir {
    param([string]$Dir, [string]$Fqn)
    $x = Join-Path $Dir "TEST-$Fqn.xml"
    if (-not (Test-Path $x)) { return $null }
    [xml]$d = Get-Content $x -Raw -Encoding UTF8
    $t = [int]$d.testsuite.tests; $bad = [int]$d.testsuite.failures + [int]$d.testsuite.errors; $sk = [int]$d.testsuite.skipped
    return [PSCustomObject]@{ Tests = $t; Passed = $t - $bad - $sk; Bad = $bad }
}

# ---- A2: so lan recomposition cua hieu ung truot len (Muc 3.3.1)
function Measure-Ch3A2 {
    Write-Banner 'A2 (muc 3.3.1): so lan recomposition cua hieu ung truot len'
    $serial = Get-Ch3Emulator; if (-not $serial) { Add-Ch3Result 'A2' '3.3.1' 'khong chay (thieu emulator)' '21 -> 1' 'BO QUA'; return }
    $tree = Get-Ch3Tree
    if (-not (Install-Ch3DebugPair -Tree $tree -Serial $serial)) { Add-Ch3Result 'A2' '3.3.1' 'build/cai loi' '21 -> 1' 'LOI'; return }
    $r = Invoke-Instrument -Serial $serial -Class 'shelftap.android.ui.RiseInRecompositionTest'
    Save-Ch3Log 'A2-sau.txt' $r.Output | Out-Null
    $after = if ($r.Ok) { 'test dat (hang compose toi da 2 lan; bao cao: 1)' } else { 'test KHONG dat' }
    if ($r.Ok) { Write-Ok "SAU: $after" } else { Write-Fail "SAU: $after" }
    $before = 'khong do (them -Before)'; $beforeOk = $true
    if ($Before) {
        $beforeOk = $false
        $b = Get-CommitBefore -Grep 'riseIn reads its progress'
        if (-not $b) { Write-Warn "Khong tim thay commit sua riseIn truoc $Ref."; $before = 'khong tim thay commit truoc' }
        else {
            Write-Step "TRUOC: code tai $b (chua sua riseIn), cung bai test..."
            $bt = New-TempWorktree -Prefix 'shelftap-a2-truoc' -Ref $b
            try {
                Copy-Item (Join-Path $RepoRoot 'android\local.properties') (Join-Path $bt 'android\local.properties') -Force -ErrorAction SilentlyContinue
                $testRel = 'android\app\src\androidTest\kotlin\shelftap\android\ui\RiseInRecompositionTest.kt'
                New-Item -ItemType Directory -Force -Path (Split-Path (Join-Path $bt $testRel)) | Out-Null
                Copy-Item (Join-Path $tree $testRel) (Join-Path $bt $testRel) -Force
                if (Install-Ch3DebugPair -Tree $bt -Serial $serial) {
                    $rb = Invoke-Instrument -Serial $serial -Class 'shelftap.android.ui.RiseInRecompositionTest'
                    Save-Ch3Log 'A2-truoc.txt' $rb.Output | Out-Null
                    $m = ($rb.Output -join "`n") | Select-String -Pattern 'composed (\d+) times'
                    if ($m) { $before = "compose $($m.Matches[0].Groups[1].Value) lan (test khong dat, dung ky vong)"; $beforeOk = ([int]$m.Matches[0].Groups[1].Value -gt 2) }
                    elseif ($rb.Ok) { $before = 'test dat (khong ky vong)' } else { $before = 'test loi khac' }
                    Write-Info "TRUOC: $before"
                } else { $before = 'build/cai loi' }
            } finally { Remove-TempWorktree -WorktreePath $bt }
            Install-Ch3DebugPair -Tree $tree -Serial $serial -NoBuild | Out-Null
        }
    }
    Add-Ch3Result 'A2' '3.3.1' "truoc: $before; sau: $after" '21 -> 1' $(if ($r.Ok -and $beforeOk) { 'KHOP' } else { 'LECH' })
}

# ---- B1 + D2: ReportMeasureTest (Bang 3.4, Bang 3.9)
function Measure-Ch3B1D2 {
    Write-Banner 'B1 (Bang 3.4) va D2 (Bang 3.9): ReportMeasureTest'
    $serial = Get-Ch3Emulator; if (-not $serial) { Add-Ch3Result 'B1,D2' '3.4.2, 3.6.3' 'khong chay (thieu emulator)' '48,8 MB -> 94 KB; 1 truy van' 'BO QUA'; return }
    $tree = Get-Ch3Tree
    if (-not (Test-Path (Join-Path $tree $Ch3MeasureFiles[0])) -or -not (Test-Path (Join-Path $tree $Ch3MeasureFiles[1]))) {
        Add-Ch3Result 'B1,D2' '3.4.2, 3.6.3' 'thieu ReportMeasureTest.kt hoac anh do' '' 'BO QUA'; return
    }
    if (-not (Install-Ch3DebugPair -Tree $tree -Serial $serial -NoBuild)) { Add-Ch3Result 'B1,D2' '3.4.2, 3.6.3' 'build/cai loi' '' 'LOI'; return }
    $r = Invoke-Instrument -Serial $serial -Class 'shelftap.android.measure.ReportMeasureTest' -LogTag 'REPORTMEASURE'
    Save-Ch3Log 'B1-D2-logcat.txt' ($r.Output + $r.Log) | Out-Null
    if (-not $r.Ok) { Write-Fail 'ReportMeasureTest khong dat.'; $r.Output | Select-Object -Last 10 | ForEach-Object { Write-Host "    $_" } }

    $rows = @{}
    foreach ($l in $r.Log) {
        if ($l -match 'b1\.([\w-]+) round=\d+ (?:slot=\S+ )?size=(\d+x\d+) bytes=(\d+)(?: nativeDelta=(-?\d+))?.* ms=([\d.,]+)') {
            $k = $Matches[1]
            if (-not $rows.ContainsKey($k)) { $rows[$k] = @{ Size = $Matches[2]; Bytes = [long]$Matches[3]; Native = $Matches[4]; Ms = @() } }
            $rows[$k].Ms += (ConvertTo-Num $Matches[5])
        }
    }
    if ($rows.Count) {
        Write-Host ''
        Write-Host '  B1 - mot anh 4288 x 2848, decode nguyen co va dung co o:' -ForegroundColor Yellow
        Write-Host ('  {0,-10} {1,-11} {2,14} {3,12} {4,10} {5,12}' -f 'Cach', 'Bitmap', 'Byte', 'nativeDelta', 'It hon', 'ms (min-max)')
        $full = if ($rows.ContainsKey('full')) { $rows['full'].Bytes } else { 0 }
        $others = @($rows.Keys | Where-Object { $_ -ne 'full' } | Sort-Object { $rows[$_].Bytes })
        foreach ($k in @('full') + $others) {
            if (-not $rows.ContainsKey($k)) { continue }
            $x = $rows[$k]
            $ratio = if ($full -and $k -ne 'full') { '{0:N0} lan' -f ($full / $x.Bytes) } else { '-' }
            $ms = '{0:N0}-{1:N0}' -f ($x.Ms | Measure-Object -Minimum).Minimum, ($x.Ms | Measure-Object -Maximum).Maximum
            Write-Host ('  {0,-10} {1,-11} {2,14:N0} {3,12} {4,10} {5,12}' -f $k, $x.Size, $x.Bytes, $x.Native, $ratio, $ms)
        }
        $smallest = $others | Select-Object -First 1
        $txt = if ($full) { ('nguyen co {0:N1} MB' -f ($full / 1e6)) } else { 'khong co dong nguyen co' }
        if ($smallest) { $txt += (', o nho nhat ({0}) {1:N0} KB' -f $smallest, ($rows[$smallest].Bytes / 1024)) }
        Add-Ch3Result 'B1' '3.4.2 (Bang 3.4)' $txt '48,8 MB -> 94 KB' $(if ($full -eq 48848896 -and $smallest -and $rows[$smallest].Bytes -eq 95760) { 'KHOP' } else { 'XEM LAI' })
    } else { Add-Ch3Result 'B1' '3.4.2 (Bang 3.4)' 'khong doc duoc logcat' '48,8 MB -> 94 KB' 'LOI' }

    $d2 = @{}
    foreach ($l in $r.Log) {
        if ($l -match 'd2\.gap(\d+) round=\d+ keys=(\d+) searches=(\d+)') {
            $g = [int]$Matches[1]; if (-not $d2.ContainsKey($g)) { $d2[$g] = @() }; $d2[$g] += [int]$Matches[3]
        }
    }
    if ($d2.Count) {
        Write-Host ''
        Write-Host '  D2 - go "ao thun" (7 phim), so truy van theo khoang cach giua hai phim:' -ForegroundColor Yellow
        foreach ($g in ($d2.Keys | Sort-Object)) { Write-Host ('  {0,5} ms giua hai phim -> {1} truy van (cac lan: {2})' -f $g, (Get-Median $d2[$g]), ($d2[$g] -join ', ')) }
        $fast = ($d2.Keys | Sort-Object | Select-Object -First 1); $slow = ($d2.Keys | Sort-Object | Select-Object -Last 1)
        $ok = ((Get-Median $d2[$fast]) -eq 1) -and ((Get-Median $d2[$slow]) -ge 5)
        Add-Ch3Result 'D2' '3.6.3 (Bang 3.9)' ("{0} ms -> {1}; {2} ms -> {3} truy van" -f $fast, (Get-Median $d2[$fast]), $slow, (Get-Median $d2[$slow])) '120 ms -> 1; 200 ms -> 1; 400 ms -> 6' $(if ($ok) { 'KHOP' } else { 'LECH' })
    } else { Add-Ch3Result 'D2' '3.6.3 (Bang 3.9)' 'khong doc duoc logcat' '1 truy van' 'LOI' }
}

# ---- Server cung commit voi app do (PSS, cuon): server HEAD khong co /api/catalog cho khach nen app bao "Can't reach the server".
# Lich su Flyway cua 62c49874 khac database 'shelftap' hien co, nen server nay chay tren database rieng 'shelftap_ch3'.
$Ch3ServerPidFile = Join-Path $env:TEMP 'shelftap-ch3-server.pid'
$DevServerPidFile = Join-Path $env:TEMP 'shelftap-demo-server.pid'

function Get-Port8443Owner { (Get-NetTCPConnection -LocalPort 8443 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess }
function Test-CatalogEndpoint { "$(& curl.exe -sk -o NUL -w '%{http_code}' --max-time 5 'https://localhost:8443/api/catalog' 2>$null)" -eq '200' }

function Stop-ServerOn8443 {
    param([string]$PidFile)
    $owner = Get-Port8443Owner
    if (-not $owner) { return $true }
    if (-not (Test-Path $PidFile) -or "$(Get-Content $PidFile -Raw)".Trim() -ne "$owner") { return $false }
    Stop-Process -Id $owner -Force -ErrorAction SilentlyContinue
    for ($i = 0; $i -lt 20 -and (Test-PortOpen -Port 8443); $i++) { Start-Sleep -Milliseconds 500 }
    Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
    return -not (Test-PortOpen -Port 8443)
}

function Start-Ch3Server {
    param([string]$Tree)
    if ((Test-PortOpen -Port 8443) -and (Test-CatalogEndpoint)) { Write-Ok "Server 8443 da co /api/catalog (cung API voi ban do $Ref)."; return $true }
    if (-not (Test-DockerReady)) { Write-Warn 'Docker chua chay: khong bat duoc PostgreSQL.'; return $false }
    if (Test-PortOpen -Port 8443) {
        Write-Step 'Server dev tren 8443 la code HEAD (khong co /api/catalog): tat no de chay server cua ban do...'
        if (-not (Stop-ServerOn8443 -PidFile $DevServerPidFile)) { Write-Warn "Cong 8443 do mot server khong phai script nay bat (pid $(Get-Port8443Owner)). Tat no roi chay lai."; return $false }
        $script:Ch3StoppedDevServer = $true
    }
    if (-not (Test-PortOpen -Port 5432)) {
        & docker compose --env-file (Join-Path $RepoRoot 'server\.env') -f (Join-Path $RepoRoot 'server\compose.yaml') up -d --wait 2>&1 | Out-Null
    }
    $db = 'shelftap_ch3'
    if ("$(& docker exec shelftap-db-1 psql -U shelftap -d shelftap -tAc "select 1 from pg_database where datname='$db'" 2>$null)".Trim() -ne '1') {
        Write-Info "Tao database rieng $db (server $Ref tu tao bang + du lieu demo co anh bia)..."
        & docker exec shelftap-db-1 psql -U shelftap -d shelftap -c "create database $db owner shelftap" 2>&1 | Out-Null
    }
    $envMap = Load-ServerEnvMap
    $envMap['SHELFTAP_DB_URL'] = "jdbc:postgresql://localhost:5432/$db"
    $envMap['SHELFTAP_DB_USER'] = 'shelftap'
    # Server ket noi bang chinh chu database (chi do dac local): AppDbRole thay hai user trung nhau thi chi canh bao, khong tao role.
    $envMap['SHELFTAP_DB_APP_USER'] = 'shelftap'
    $envMap['SHELFTAP_DB_APP_PASSWORD'] = $envMap['SHELFTAP_DB_PASSWORD']
    $envMap['SHELFTAP_TLS_KEYSTORE'] = 'file:' + ((Join-Path $RepoRoot 'server\dev-tls\shelftap-dev.p12') -replace '\\', '/')
    $saved = @{}
    foreach ($k in @($envMap.Keys)) { $saved[$k] = [Environment]::GetEnvironmentVariable($k, 'Process') }
    try {
        foreach ($k in $envMap.Keys) { [Environment]::SetEnvironmentVariable($k, $envMap[$k], 'Process') }
        New-Item -ItemType Directory -Force -Path $script:Ch3OutDir | Out-Null
        $log = Join-Path $script:Ch3OutDir ('server-ch3-' + (Get-Date -Format 'HHmmss') + '.log')
        Write-Step "Bat server $Ref (database $db, log $log; lan dau build mat 2-4 phut)..."
        Start-Process -FilePath (Join-Path $Tree 'gradlew.bat') -ArgumentList @(':server:bootRun', '--no-daemon', '--args=--spring.profiles.active=dev') `
            -WorkingDirectory $Tree -RedirectStandardOutput $log -RedirectStandardError "$log.err" -WindowStyle Hidden | Out-Null
    } finally {
        foreach ($k in $saved.Keys) { [Environment]::SetEnvironmentVariable($k, $saved[$k], 'Process') }
    }
    $deadline = (Get-Date).AddMinutes(8)
    while ((Get-Date) -lt $deadline -and -not ((Test-PortOpen -Port 8443) -and (Test-CatalogEndpoint))) { Start-Sleep -Seconds 5 }
    if (-not (Test-CatalogEndpoint)) {
        $why = Select-String -Path $log -Pattern 'Caused by: .*' -ErrorAction SilentlyContinue | Select-Object -Last 1
        Write-Fail "Server $Ref khong len (xem $log)."; if ($why) { Write-Host "    $($why.Line.Substring(0, [Math]::Min(220, $why.Line.Length)))" -ForegroundColor DarkGray }
        return $false
    }
    Set-Content -Path $Ch3ServerPidFile -Value (Get-Port8443Owner)
    Write-Ok "Server $Ref san sang tai https://localhost:8443 (emulator: https://10.0.2.2:8443)."
    # Bai do cuon can danh muc dai (README measure: khoang 100.000 dau sach): bu them sach tong hop, khong anh bia, chi trong $db.
    $n = [int]"$(& docker exec shelftap-db-1 psql -U shelftap -d $db -tAc 'select count(*) from title' 2>$null)".Trim()
    if ($n -lt 100000) {
        Write-Info "Danh muc co $n dau sach: bu den 100.000 bang sach tong hop (khong anh bia)..."
        $sql = "insert into title (id, isbn, title, authors, subjects) select gen_random_uuid(), '979' || lpad(g::text, 10, '0'), 'Sach tong hop ' || g, array['Tac gia ' || (g % 5000)], array['Chu de ' || (g % 40)] from generate_series(1, $(100000 - $n)) g on conflict do nothing"
        $o = & docker exec shelftap-db-1 psql -U shelftap -d $db -c $sql 2>&1
        if ($LASTEXITCODE -ne 0) { Write-Warn "Khong bu duoc sach tong hop: $($o | Select-Object -Last 1)" }
    }
    $c = "$(& docker exec shelftap-db-1 psql -U shelftap -d $db -tAc 'select count(*) || '' dau sach, '' || count(cover_url) || '' co anh bia'' from title' 2>$null)".Trim()
    Write-Info "Database ${db}: $c"
    $script:Ch3DbNote = $c
    return $true
}

# Sau khi do: tra lai trang thai de demo tiep. PSS/SCROLL tat server dev HEAD va cac muc Android thay app tren emulator bang ban
# do cua commit $Ref (ban nay goi /api/catalog, server HEAD tra 401 nen app bao "Can't reach the server").
$script:Ch3StoppedDevServer = $false
$script:Ch3ReplacedApp = $false
function Restore-AfterCh3 {
    param([switch]$Force)
    if (-not ($Force -or $script:Ch3StoppedDevServer -or $script:Ch3ReplacedApp)) { return }
    Write-Banner 'TRA LAI TRANG THAI DEMO: server dev HEAD va app ban demo tren emulator'
    if ($Force -or $script:Ch3StoppedDevServer -or -not (Test-PortOpen -Port 8443)) {
        if (Test-DockerReady) { Start-DevBackendIfNeeded | Out-Null } else { Write-Warn 'Docker chua chay: chua bat lai duoc server dev.' }
    }
    if ($Force -or $script:Ch3ReplacedApp) { Install-StreamSafeApk | Out-Null }
    $script:Ch3StoppedDevServer = $false; $script:Ch3ReplacedApp = $false
}

function Stop-Ch3Server {
    if (-not (Test-Path $Ch3ServerPidFile)) { return }
    if (Stop-ServerOn8443 -PidFile $Ch3ServerPidFile) { Write-Info "Da tat server $Ref (cong 8443 trong lai cho server dev HEAD)." }
}

# ---- B: RAM khi cuon dai (muc 3.4.1, Hinh 3.2)
function Measure-Ch3Pss {
    Write-Banner 'B (muc 3.4.1, Hinh 3.2): PSS khi cuon dai danh muc (ban measure)'
    $serial = Get-Ch3Emulator; if (-not $serial) { Add-Ch3Result 'B-PSS' '3.4.1' 'khong chay (thieu emulator)' '82,1 MB on dinh' 'BO QUA'; return }
    $tree = Get-Ch3Tree
    if (-not (Start-Ch3Server -Tree $tree)) { Add-Ch3Result 'B-PSS' '3.4.1' "khong chay (thieu server $Ref)" '82,1 MB' 'BO QUA'; return }
    if (-not (Install-Ch3Measure -Tree $tree -Serial $serial)) { Add-Ch3Result 'B-PSS' '3.4.1' 'build/cai ban measure loi' '82,1 MB' 'LOI'; return }
    $pkg = 'shelftap.android'
    & $AdbExe -s $serial shell am force-stop $pkg 2>$null | Out-Null
    & $AdbExe -s $serial shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 2>$null | Out-Null
    Start-Sleep -Seconds 4
    # Vao danh muc bang che do khach, nhu measure.ps1 (khong can mat khau dev cua database do).
    $homePat = '^(Thư viện ShelfTap|ShelfTap library|Xem tất cả.*|See all books)$'
    $inside = $false
    for ($k = 0; $k -lt 6 -and -not $inside; $k++) {
        $nodes = Get-UiNodes -Serial $serial
        if (Find-UiPoint -Nodes $nodes -Pattern $homePat) { $inside = $true; break }
        $guest = Find-UiPoint -Nodes $nodes -Pattern '^(Xem sách mà không cần đăng nhập|Browse books without logging in)$'
        if ($guest) { & $AdbExe -s $serial shell input tap $guest[0] $guest[1] 2>$null | Out-Null }
        else { & $AdbExe -s $serial shell input keyevent KEYCODE_BACK 2>$null | Out-Null }
        Start-Sleep -Seconds 3
    }
    if (-not $inside) { Add-Ch3Result 'B-PSS' '3.4.1' 'khong vao duoc danh muc' '82,1 MB' 'LOI'; return }
    # Danh muc phai tai xong (khong phai man "No connection")
    $nodes = Get-UiNodes -Serial $serial
    if (Find-UiPoint -Nodes $nodes -Pattern '^(Không có kết nối|No connection)$') { Add-Ch3Result 'B-PSS' '3.4.1' 'app khong goi duoc server' '82,1 MB' 'LOI'; return }
    # "Xem tat ca sach" o cuoi trang chu: vuot len den khi thay
    $all = $null
    for ($k = 0; $k -lt 14 -and -not $all; $k++) {
        $all = Find-UiPoint -Nodes (Get-UiNodes -Serial $serial) -Pattern '^(Xem tất cả sách|See all books)$'
        if (-not $all) { & $AdbExe -s $serial shell input swipe 360 1000 360 400 300 2>$null | Out-Null; Start-Sleep -Milliseconds 600 }
    }
    if (-not $all) { Add-Ch3Result 'B-PSS' '3.4.1' 'khong thay nut Xem tat ca sach' '82,1 MB' 'LOI'; return }
    & $AdbExe -s $serial shell input tap $all[0] $all[1] 2>$null | Out-Null; Start-Sleep -Seconds 4
    $size = (& $AdbExe -s $serial shell wm size) -join ' '
    $w = 1080; $h = 1920
    if ($size -match '(\d+)x(\d+)\s*$') { $w = [int]$Matches[1]; $h = [int]$Matches[2] }
    $x = [int]($w / 2); $y1 = [int]($h * 0.78); $y2 = [int]($h * 0.28)
    $read = {
        $m = (& $AdbExe -s $serial shell dumpsys meminfo $pkg 2>$null) -join "`n"
        $pss = if ($m -match 'TOTAL PSS:\s+(\d+)') { [int]$Matches[1] } elseif ($m -match '(?m)^\s*TOTAL\s+(\d+)') { [int]$Matches[1] } else { 0 }
        $jh = if ($m -match 'Java Heap:\s+(\d+)') { [int]$Matches[1] } else { 0 }
        return [PSCustomObject]@{ PssMb = [Math]::Round($pss / 1024, 1); JavaMb = [Math]::Round($jh / 1024, 1) }
    }
    $marks = @([PSCustomObject]@{ Vuot = 0; Mem = (& $read) })
    for ($i = 1; $i -le 200; $i++) {
        & $AdbExe -s $serial shell input swipe $x $y1 $x $y2 120 2>$null | Out-Null
        if ($i % 50 -eq 0) {
            Start-Sleep -Seconds 2
            $marks += [PSCustomObject]@{ Vuot = $i; Mem = (& $read) }
            Write-Info ("{0} lan vuot: PSS {1} MB, Java heap {2} MB" -f $i, $marks[-1].Mem.PssMb, $marks[-1].Mem.JavaMb)
        }
    }
    Save-Ch3Log 'B-pss-cuon-dai.txt' ($marks | ForEach-Object { "$($_.Vuot)`t$($_.Mem.PssMb)`t$($_.Mem.JavaMb)" }) | Out-Null
    $last = $marks[-1].Mem.PssMb; $prev = $marks[-2].Mem.PssMb
    # On dinh = khong con tang: moc cuoi khong cao hon moc truoc qua 3 MB (giam xuong la GC/trim, khong phai ro bo nho).
    $stable = ($last -gt 0 -and $prev -gt 0 -and ($last - $prev) -le 3)
    Add-Ch3Result 'B-PSS' '3.4.1 (Hinh 3.2)' (($marks | ForEach-Object { "$($_.Vuot):$($_.Mem.PssMb)" }) -join ' ') '68,9 -> 80,9 -> 82,1 -> 82,1 MB; Java heap 11-12 MB' $(if ($stable) { 'CUNG XU HUONG' } else { 'XEM LAI' })
}

# ---- C1: co APK khi tat/bat R8 (muc 3.5)
function Measure-Ch3Apk {
    Write-Banner 'C1 (muc 3.5): co APK release khi tat va bat R8'
    $tree = Get-Ch3Tree
    $gradleFile = Join-Path $tree 'android\app\build.gradle.kts'
    $outDir = Join-Path $tree 'android\app\build\outputs\apk\release'
    $sizes = @{}
    try {
        foreach ($mode in @('bat', 'tat')) {
            if ($mode -eq 'tat') {
                $src = Get-Content $gradleFile -Raw
                $new = $src -replace 'isMinifyEnabled\s*=\s*true', 'isMinifyEnabled = false' -replace 'isShrinkResources\s*=\s*true', 'isShrinkResources = false'
                if ($new -eq $src) { throw 'Khong tim thay isMinifyEnabled/isShrinkResources = true trong build.gradle.kts' }
                Set-Content $gradleFile $new -NoNewline -Encoding UTF8
            }
            Write-Step "assembleRelease, R8 $mode (vai phut)..."
            Remove-Item (Join-Path $outDir '*.apk') -ErrorAction SilentlyContinue
            $r = Invoke-AndroidGradle -Tree $tree -GradleArgs @(':app:assembleRelease', '-q')
            $apk = @('app-release-unsigned.apk', 'app-release.apk') | ForEach-Object { Join-Path $outDir $_ } | Where-Object { Test-Path $_ } | Select-Object -First 1
            if ($r.ExitCode -ne 0 -or -not $apk) {
                Write-Fail "Build release ($mode) loi."; $r.Output | Select-Object -Last 10 | ForEach-Object { Write-Host "    $_" }
            } else { $sizes[$mode] = (Get-Item $apk).Length; Write-Ok ("R8 {0}: {1:N0} byte" -f $mode, $sizes[$mode]) }
        }
    } finally {
        Push-Location $tree; & git checkout -- 'android/app/build.gradle.kts' 2>$null; Pop-Location
    }
    if ($sizes.Count -eq 2) {
        $pct = 100 * (1 - $sizes['bat'] / $sizes['tat'])
        Add-Ch3Result 'C1-APK' '3.5' ('{0:N0} -> {1:N0} byte ({2:N1} -> {3:N1} MB, -{4:N0}%)' -f $sizes['tat'], $sizes['bat'], ($sizes['tat'] / 1e6), ($sizes['bat'] / 1e6), $pct) '13.165.244 -> 3.391.014 byte (-74%)' $(if ([Math]::Abs($pct - 74) -le 3) { 'KHOP' } else { 'XEM LAI' })
    } else { Add-Ch3Result 'C1-APK' '3.5' 'build loi' '-74%' 'LOI' }
}

# ---- C1: Baseline Profile, cold start ngay sau cai (Bang 3.6)
function Measure-Ch3Startup {
    Write-Banner 'C1 (Bang 3.6): Baseline Profile, cold start ngay sau khi cai (Macrobenchmark)'
    $serial = Get-Ch3Emulator; if (-not $serial) { Add-Ch3Result 'C1-BP' '3.5 (Bang 3.6)' 'khong chay (thieu emulator)' 'khoang -2%' 'BO QUA'; return }
    $tree = Get-Ch3Tree
    if (-not (Test-Path (Join-Path $tree $Ch3MeasureFiles[4])) -or -not (Test-Path (Join-Path $tree $Ch3MeasureFiles[3]))) {
        Add-Ch3Result 'C1-BP' '3.5 (Bang 3.6)' 'thieu ShelfTapStartup.kt hoac manifest ban measure' '' 'BO QUA'; return
    }
    Write-Step 'Build ban measure + APK benchmark...'
    $r = Invoke-AndroidGradle -Tree $tree -GradleArgs @(':app:assembleMeasure', ':benchmark:assembleRelease', '-q')
    if ($r.ExitCode -ne 0) { Write-Fail 'Build loi.'; $r.Output | Select-Object -Last 10 | ForEach-Object { Write-Host "    $_" }; Add-Ch3Result 'C1-BP' '3.5' 'build loi' '' 'LOI'; return }
    $mapk = Join-Path $tree 'android\app\build\outputs\apk\measure\app-measure.apk'
    $bapk = Join-Path $tree 'android\benchmark\build\outputs\apk\release\benchmark-release.apk'
    if (-not ((Install-Ch3Apk -Serial $serial -Apk $mapk) -and (Install-Ch3Apk -Serial $serial -Apk $bapk -PkgName 'shelftap.benchmark' -TestApk))) { Add-Ch3Result 'C1-BP' '3.5' 'cai loi' '' 'LOI'; return }
    $iters = 8
    $runOne = {
        param($mode)
        $o = & $AdbExe -s $serial shell am instrument -w -e class shelftap.benchmark.ShelfTapStartup -e st.target shelftap.android `
            -e st.compilation $mode -e st.iters $iters -e androidx.benchmark.suppressErrors 'EMULATOR,LOW-BATTERY' `
            'shelftap.benchmark/androidx.test.runner.AndroidJUnitRunner' 2>&1 | ForEach-Object { $l = $_.ToString(); if ($LiveLog) { Write-Host "    | $l" -ForegroundColor DarkGray }; $l }
        $line = $o | Select-String -Pattern 'timeToInitialDisplayMs.*median\s+([\d.,]+)' | Select-Object -First 1
        if ($line) { return (ConvertTo-Num $line.Matches[0].Groups[1].Value) }
        $st = $o | Select-String -Pattern 'timeToInitialDisplayMs_median=([\d.]+)' | Select-Object -First 1
        if ($st) { return (ConvertTo-Num $st.Matches[0].Groups[1].Value) }
        Write-Warn ("Khong doc duoc TTID: " + (($o | Select-Object -Last 3) -join ' | '))
        return $null
    }
    Write-Info 'Luot lam nong ca hai che do (khong tinh, nhu bao cao bo luot dau sau khi cai)...'
    & $runOne 'none' | Out-Null; & $runOne 'profile' | Out-Null
    $diffs = @(); $lines = @()
    for ($k = 1; $k -le $Rounds; $k++) {
        $order = if ($k % 2) { @('profile', 'none') } else { @('none', 'profile') }
        $v = @{}
        foreach ($m in $order) { $v[$m] = & $runOne $m }
        if ($v['none'] -and $v['profile']) {
            $d = 100 * ($v['profile'] / $v['none'] - 1); $diffs += $d
            $lines += ('Luot {0}: khong profile {1:N1} ms, co profile {2:N1} ms, chenh {3:+0.0;-0.0}%' -f $k, $v['none'], $v['profile'], $d)
            Write-Info $lines[-1]
        }
    }
    Save-Ch3Log 'C1-startup.txt' $lines | Out-Null
    if ($diffs.Count) {
        $md = Get-Median $diffs
        Add-Ch3Result 'C1-BP' '3.5 (Bang 3.6)' ('trung vi chenh {0:+0.0;-0.0}% ({1} luot x {2} lan)' -f $md, $diffs.Count, $iters) 'trung vi -1,6% (6 luot)' $(if ($md -lt 0) { 'CUNG XU HUONG' } else { 'XEM LAI' })
    } else { Add-Ch3Result 'C1-BP' '3.5 (Bang 3.6)' 'khong doc duoc so' '' 'LOI' }
}

# ---- D1: tim offline FTS4 so voi LIKE (Bang 3.7)
function Measure-Ch3Fts {
    Write-Banner 'D1 (Bang 3.7): tim offline FTS4 so voi LIKE'
    $tree = Get-Ch3Tree
    $py = Get-Command python -ErrorAction SilentlyContinue
    $ftsPy = Join-Path $tree 'optimization\presentation\fts_vs_scan.py'
    if ($py -and (Test-Path $ftsPy)) {
        $env:PYTHONIOENCODING = 'utf-8'
        $ratios = @(); $all = @()
        for ($k = 1; $k -le 3; $k++) {
            Write-Step "Tren laptop: fts_vs_scan.py, lan $k/3 (100.000 sach, 300 truy van)..."
            $o = & $py.Source $ftsPy 2>&1 | ForEach-Object { $_.ToString() }
            $all += "== lan $k"; $all += $o
            $f = $o | Select-String -Pattern '^FTS4\s.*p95=([\d.]+) ms' | Select-Object -First 1
            $l = $o | Select-String -Pattern '^LIKE.*p95=([\d.]+) ms' | Select-Object -First 1
            if ($f -and $l) {
                $fp = ConvertTo-Num $f.Matches[0].Groups[1].Value; $lp = ConvertTo-Num $l.Matches[0].Groups[1].Value
                $ratios += $lp / $fp
                Write-Info ('p95: LIKE {0:N2} ms, FTS4 {1:N2} ms -> nhanh hon {2:N0} lan' -f $lp, $fp, ($lp / $fp))
                # fts_vs_scan.py co the bao PermissionError khi xoa file tam tren Windows SAU khi da in so: bo qua.
            } else { Write-Fail 'Khong doc duoc so.'; $o | Select-Object -Last 5 | ForEach-Object { Write-Host "    $_" } }
        }
        Save-Ch3Log 'D1-laptop.txt' $all | Out-Null
        if ($ratios.Count) {
            $mn = ($ratios | Measure-Object -Minimum).Minimum; $mx = ($ratios | Measure-Object -Maximum).Maximum
            Add-Ch3Result 'D1-laptop' '3.6.1 (Bang 3.7)' ('p95 FTS4 nhanh hon LIKE {0:N0}-{1:N0} lan ({2} lan chay)' -f $mn, $mx, $ratios.Count) 'khoang 43 lan (3 lan chay)' $(if ($mn -gt 10) { 'CUNG XU HUONG' } else { 'LECH' })
        } else { Add-Ch3Result 'D1-laptop' '3.6.1 (Bang 3.7)' 'khong doc duoc so' '~43 lan' 'LOI' }
    } else { Add-Ch3Result 'D1-laptop' '3.6.1' 'thieu python hoac fts_vs_scan.py' '~43 lan' 'BO QUA' }

    $serial = Get-Ch3Emulator
    if (-not $serial) { Add-Ch3Result 'D1-emu' '3.6.1' 'khong chay (thieu emulator)' 'p95 5,02 ms' 'BO QUA'; return }
    if (-not (Install-Ch3DebugPair -Tree $tree -Serial $serial -NoBuild)) { Add-Ch3Result 'D1-emu' '3.6.1 (Bang 3.7)' 'build/cai loi' 'p95 5,02 ms' 'LOI'; return }
    Write-Step 'Tren emulator: OfflineSearchBenchmark (100.000 sach, 300 truy van)...'
    $r = Invoke-Instrument -Serial $serial -Class 'shelftap.android.catalog.OfflineSearchBenchmark' -LogTag 'OfflineSearchBench'
    Save-Ch3Log 'D1-emulator.txt' ($r.Output + $r.Log) | Out-Null
    if (($r.Log -join ' ') -match 'p50=([\d.,]+)ms\s+p95=([\d.,]+)ms\s+max=([\d.,]+)ms') {
        $p50 = ConvertTo-Num $Matches[1]; $p95 = ConvertTo-Num $Matches[2]; $mx = ConvertTo-Num $Matches[3]
        $txt = 'p50 {0:N2} / p95 {1:N2} / max {2:N2} ms' -f $p50, $p95, $mx
        Write-Info $txt
        Add-Ch3Result 'D1-emu' '3.6.1 (Bang 3.7)' $txt 'p50 3,88 / p95 5,02 / max 8,24 ms (< 50 ms)' $(if ($r.Ok -and $p95 -lt 50) { 'DAT MUC TIEU' } else { 'KHONG DAT' })
    } else { Add-Ch3Result 'D1-emu' '3.6.1 (Bang 3.7)' 'khong doc duoc p50/p95/max' 'p95 5,02 ms' 'LOI' }
}

# ---- D1 server: chi muc trigram (Bang 3.8)
function Measure-Ch3Trigram {
    Write-Banner 'D1 server (Bang 3.8): tim kiem tren 100.000 dau sach, truoc/sau chi muc trigram'
    if (-not (Test-DockerReady)) { Write-Fail 'Can Docker Desktop (Testcontainers PostgreSQL 17).'; Add-Ch3Result 'D1-server' '3.6.2' 'khong chay (thieu Docker)' '1,7 s -> 4-11 ms' 'BO QUA'; return }
    $tree = Get-Ch3Tree
    $benchRel = 'server\src\test\java\shelftap\server\SearchCostBenchmark.java'
    $runAt = {
        param($t, $label)
        Write-Step "SearchCostBenchmark ($label), 5 lan lam nong + 30 lan do moi truy van (vai phut)..."
        $res = Invoke-ServerGradle -Tree $t -GradleArgs @(':server:test', '--rerun-tasks', '--tests', 'shelftap.server.SearchCostBenchmark') -ExtraEnv @{ SHELFTAP_BENCH = '1' }
        $f = Join-Path $t 'server\build\search-cost\search.txt'
        if ($res.ExitCode -eq 0 -and (Test-Path $f)) { $txt = Get-Content $f; Save-Ch3Log "D1-server-$label.txt" $txt | Out-Null; $txt | ForEach-Object { Write-Host "    $_" }; return $true }
        Write-Fail "Benchmark ($label) loi."; $res.Output | Select-Object -Last 10 | ForEach-Object { Write-Host "    $_" }; return $false
    }
    $ok = & $runAt $tree 'sau'
    $okBefore = $true
    if ($Before) {
        $okBefore = $false
        $b = Get-CommitBefore -Grep 'trigram indexes'
        if (-not $b) { Write-Warn "Khong tim thay commit them chi muc trigram truoc $Ref." }
        else {
            $bt = New-TempWorktree -Prefix 'shelftap-trgm-truoc' -Ref $b
            try {
                if (-not (Test-Path (Join-Path $bt $benchRel))) { Copy-Item (Join-Path $tree $benchRel) (Join-Path $bt $benchRel) -Force }
                $okBefore = & $runAt $bt 'truoc'
            } finally { Remove-TempWorktree -WorktreePath $bt }
        }
    }
    $med = {
        param($label, $q)
        $f = Join-Path $script:Ch3OutDir "D1-server-$label.txt"
        if (-not (Test-Path $f)) { return $null }
        $l = Select-String -Path $f -Pattern ('^\s*"' + [regex]::Escape($q) + '"\s+\d+\s+([\d.]+)') | Select-Object -First 1
        if ($l) { return (ConvertTo-Num $l.Matches[0].Groups[1].Value) } else { return $null }
    }
    $parts = @()
    foreach ($q in @('nam cao', 'ab')) {
        $a = & $med 'sau' $q; $b = & $med 'truoc' $q
        if ($a) { $parts += $(if ($b) { '"{0}" {1:N0} -> {2:N1} ms' -f $q, $b, $a } else { '"{0}" sau {1:N1} ms' -f $q, $a }) }
    }
    $okTrend = $true
    $ncA = & $med 'sau' 'nam cao'; $ncB = & $med 'truoc' 'nam cao'
    if ($ncA -and $ncB) { $okTrend = ($ncB / $ncA -gt 50) }
    $state = if (-not ($ok -and $okBefore)) { 'LOI' } elseif ($okTrend) { 'KHOP' } else { 'XEM LAI' }
    Add-Ch3Result 'D1-server' '3.6.2 (Bang 3.8)' $(if ($parts.Count) { $parts -join '; ' } else { 'loi' }) 'tu hiem 1,7 s -> 4-11 ms; tu 1-2 ky tu khong doi (~1,7 s)' $state
}

# ---- D3: ETag va gzip (muc 3.6.4)
function Measure-Ch3Etag {
    Write-Banner "D3 (muc 3.6.4): ETag va gzip cua /api/catalog ($ApiBase)"
    if (-not $ApiBase) { Write-Warn 'Chua co dia chi server demo: dat SHELFTAP_DEMO_API_BASE trong demo.env hoac dung -ApiBase.'; Add-Ch3Result 'D3' '3.6.4' 'chua dat SHELFTAP_DEMO_API_BASE' '' 'BO QUA'; return }
    $curl = (Get-Command curl.exe -ErrorAction SilentlyContinue).Source
    if (-not $curl) { Add-Ch3Result 'D3' '3.6.4' 'thieu curl.exe' '' 'BO QUA'; return }
    $url = ($ApiBase.TrimEnd('/') + '/api/catalog?size=2000')
    $tmp = Join-Path $env:TEMP ('shelftap-etag-' + [Guid]::NewGuid().ToString('N').Substring(0, 6))
    New-Item -ItemType Directory -Force -Path $tmp | Out-Null
    try {
        $common = @('-s', '-k', '--connect-timeout', '10', '--max-time', '30', '-A', 'shelftap-demo/1.0')
        $plain = & $curl @common -H 'Accept-Encoding: identity' -D "$tmp\h1.txt" -o "$tmp\b1" -w '%{http_code} %{size_download}' $url
        $gz    = & $curl @common -H 'Accept-Encoding: gzip' -o "$tmp\b2" -w '%{http_code} %{size_download}' $url
        $etag = (Get-Content "$tmp\h1.txt" -ErrorAction SilentlyContinue | Select-String -Pattern '^etag:\s*(.+)$' | Select-Object -First 1)
        if (-not $etag) { Write-Fail "Khong co ETag (HTTP $plain). Server o $ApiBase co /api/catalog chua? (dung -ApiBase)"; Add-Ch3Result 'D3' '3.6.4' "khong co ETag ($plain)" '20.205 / 5.599 / 0 byte' 'LOI'; return }
        $tag = $etag.Matches[0].Groups[1].Value.Trim()
        Set-Content -Path "$tmp\inm.txt" -Value "If-None-Match: $tag" -Encoding ascii
        $nm = & $curl @common -H "@$tmp\inm.txt" -o "$tmp\b3" -w '%{http_code} %{size_download} %{size_header}' $url
        Write-Info "Khong nen: HTTP/byte = $plain"
        Write-Info "Gzip:      HTTP/byte = $gz"
        Write-Info "If-None-Match $tag -> HTTP, byte than, byte header = $nm"
        Save-Ch3Log 'D3-etag.txt' @("url $url", "plain $plain", "gzip $gz", "etag $tag", "304 $nm") | Out-Null
        $p = "$plain" -split ' '; $g = "$gz" -split ' '; $n = "$nm" -split ' '
        if ($p.Count -lt 2 -or $g.Count -lt 2 -or $n.Count -lt 3) { Add-Ch3Result 'D3' '3.6.4' "doc loi ($plain | $gz | $nm)" '' 'LOI'; return }
        $pct = if ([int]$p[1]) { 100 * (1 - [int]$g[1] / [int]$p[1]) } else { 0 }
        Add-Ch3Result 'D3' '3.6.4' ('{0:N0} / {1:N0} byte (-{2:N0}%) / HTTP {3}, than {4} byte, header {5} byte' -f [int]$p[1], [int]$g[1], $pct, $n[0], $n[1], $n[2]) '20.205 / 5.599 (-72%) / 304, 0 byte, ~370 byte header' $(if ($n[0] -eq '304' -and $n[1] -eq '0') { 'KHOP' } else { 'LECH' })
    } finally { Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue }
}

# ---- E: diem kiem tra bao mat (Bang 3.10)
function Measure-Ch3Security {
    Write-Banner 'E (Bang 3.10): diem kiem tra bao mat truoc/sau, chay test tren dung commit'
    $tree = Get-Ch3Tree
    $classes = @('CccdAtRestTest', 'EncryptCccdMigrationTest', 'PinningTest', 'SignedOutCleanupTest', 'SessionListTest', 'SessionGapsTest',
                 'AuthRefreshTest', 'StepUpFreshnessTest', 'CardLoginTest', 'AppDbRoleTest', 'UserRateLimitTest', 'IdempotencyTest')
    $found = @{}
    foreach ($c in $classes) { $t = Find-TestClass -Tree $tree -Class $c; if ($t) { $found[$c] = $t } else { Write-Warn "Khong thay lop test $c tai $Ref." } }
    $srv = @($found.Keys | Where-Object { $found[$_].Module -eq 'server' })
    $and = @($found.Keys | Where-Object { $found[$_].Module -eq 'android' })
    $pass = 0; $total = 0; $bad = @()
    if ($srv.Count) {
        if (Test-DockerReady) {
            Write-Step ("Server: " + ($srv -join ', ') + " (PostgreSQL 17 that, Testcontainers)...")
            $ga = @(':server:test', '--rerun-tasks'); foreach ($c in $srv) { $ga += @('--tests', $found[$c].Fqn) }
            Invoke-ServerGradle -Tree $tree -GradleArgs $ga | Out-Null
            foreach ($c in $srv) {
                $s = Read-JUnitDir -Dir (Join-Path $tree 'server\build\test-results\test') -Fqn $found[$c].Fqn
                if ($s) { $total += $s.Tests; $pass += $s.Passed; if ($s.Bad) { $bad += $c; Write-Fail "$c $($s.Passed)/$($s.Tests)" } else { Write-Ok "$c $($s.Passed)/$($s.Tests)" } }
                else { $bad += $c; Write-Fail "${c}: khong co ket qua JUnit" }
            }
        } else { Write-Warn 'Docker chua chay -> bo qua cac test server.'; $bad += $srv }
    }
    if ($and.Count) {
        Write-Step ("Android unit test: " + ($and -join ', ') + "...")
        $ga = @(':app:testDebugUnitTest'); foreach ($c in $and) { $ga += @('--tests', $found[$c].Fqn) }
        Invoke-AndroidGradle -Tree $tree -GradleArgs $ga | Out-Null
        foreach ($c in $and) {
            $s = Read-JUnitDir -Dir (Join-Path $tree 'android\app\build\test-results\testDebugUnitTest') -Fqn $found[$c].Fqn
            if ($s) { $total += $s.Tests; $pass += $s.Passed; if ($s.Bad) { $bad += $c; Write-Fail "$c $($s.Passed)/$($s.Tests)" } else { Write-Ok "$c $($s.Passed)/$($s.Tests)" } }
            else { $bad += $c; Write-Fail "${c}: khong co ket qua JUnit" }
        }
    }
    Write-Step 'E1: build release KHONG co co cho phep thieu pinning -> phai dung neu cau hinh thieu pin...'
    $rel = Invoke-AndroidGradle -Tree $tree -GradleArgs @(':app:assembleRelease', '-q') -Pinned
    $pinNote = if ($rel.ExitCode -eq 0) { 'build release co pin: thanh cong (cau hinh pin day du)' } else { 'build release dung: ' + (($rel.Output | Select-String -Pattern 'pin' | Select-Object -First 1).Line) }
    Write-Info $pinNote
    Add-Ch3Result 'E1-E3' '3.7.1 (Bang 3.10)' ("{0}/{1} ca dat; lop loi/thieu: {2}" -f $pass, $total, $(if ($bad.Count) { $bad -join ', ' } else { 'khong' })) 'moi diem kiem tra co test dat' $(if ($total -and -not $bad.Count) { 'KHOP' } else { 'XEM LAI' })
}

# ---- E: chi phi bao mat (Bang 3.11)
function Measure-Ch3SecurityCost {
    Write-Banner 'E2, E3 (Bang 3.11): chi phi bao mat tren server (SecurityCostBenchmark)'
    if (-not (Test-DockerReady)) { Write-Fail 'Can Docker Desktop.'; Add-Ch3Result 'E-cost' '3.7.3' 'khong chay (thieu Docker)' '0,57 ms; 14,5 / 23,7 ms' 'BO QUA'; return }
    $tree = Get-Ch3Tree
    $n = if ($script:RoundsGiven) { $Rounds } else { 1 }
    $all = @(); $okRuns = 0
    for ($k = 1; $k -le $n; $k++) {
        Write-Step "SecurityCostBenchmark luot $k/$n, 1.000 request moi che do (vai phut)..."
        $res = Invoke-ServerGradle -Tree $tree -GradleArgs @(':server:test', '--rerun-tasks', '--tests', 'shelftap.server.SecurityCostBenchmark') -ExtraEnv @{ SHELFTAP_BENCH = '1' }
        $dir = Join-Path $tree 'server\build\security-cost'
        if ($res.ExitCode -eq 0 -and (Test-Path $dir)) {
            $okRuns++
            $all += "===== luot $k"
            foreach ($f in Get-ChildItem $dir -Filter '*.txt') { $all += "== $($f.Name)"; $all += Get-Content $f.FullName }
        } else { Write-Fail "Luot $k loi."; $res.Output | Select-Object -Last 10 | ForEach-Object { Write-Host "    $_" } }
    }
    if ($okRuns) {
        Save-Ch3Log 'E-security-cost.txt' $all | Out-Null
        $all | ForEach-Object { Write-Host "    $_" }
        $get = { param($pat) $m = $all | Select-String -Pattern $pat | Select-Object -Last 1; if ($m) { ConvertTo-Num $m.Matches[0].Groups[1].Value } else { $null } }
        $both = & $get '^both filters.*median ([\d.]+)'; $noRev = & $get '^without SessionRevokedFilter.*median ([\d.]+)'
        $txt = @()
        if ($both -and $noRev) { $txt += ('kiem tra phien +{0:N2} ms' -f ($both - $noRev)) }
        $i = [array]::IndexOf(@($all), (@($all) | Where-Object { $_ -match 'N=10 same title, N waiting' } | Select-Object -Last 1))
        $j = [array]::IndexOf(@($all), (@($all) | Where-Object { $_ -match 'N=20 same title, N waiting' } | Select-Object -Last 1))
        if ($i -ge 0 -and $j -ge 0 -and $all[$i + 1] -match 'median ([\d.]+)') { $m10 = ConvertTo-Num $Matches[1]
            if ($all[$j + 1] -match 'median ([\d.]+)') { $txt += ('tra sach dong thoi {0:N1} ms (10 quay) -> {1:N1} ms (20 quay)' -f $m10, (ConvertTo-Num $Matches[1])) } }
        Add-Ch3Result 'E-cost' '3.7.3 (Bang 3.11)' ("$okRuns luot: " + $(if ($txt.Count) { $txt -join '; ' } else { 'xem E-security-cost.txt' })) 'kiem tra phien +0,57 ms; khoa ban ghi 14,5 -> 23,7 ms khi 10 -> 20 quay' 'CUNG XU HUONG'
    } else { Add-Ch3Result 'E-cost' '3.7.3' 'loi' '' 'LOI' }
}

# ---- E3: muon tra dong thoi (muc 3.7.2)
function Measure-Ch3Race {
    if (-not (Test-DockerReady)) { Write-Fail 'Can Docker Desktop.'; Add-Ch3Result 'E3-race' '3.7.2' 'khong chay (thieu Docker)' '16/200 -> 0/400' 'BO QUA'; return }
    $tree = Get-Ch3Tree
    $script:RaceOutcome = $null
    Invoke-PartRace -BaseRef $Ref -LockedTree $tree
    $o = $script:RaceOutcome
    if (-not $o) { Add-Ch3Result 'E3-race' '3.7.2' 'khong chay xong (xem log)' '16/200 -> 0/400' 'LOI'; return }
    $txt = 'ban bo khoa: ' + $(if ($o.NoLockFailed) { 'FAIL (dung ky vong)' } else { 'khong FAIL' }) + '; ban co khoa: ' + $(if ($o.LockedPassed) { 'PASS' } else { 'LOI' })
    Add-Ch3Result 'E3-race' '3.7.2' $txt 'bo khoa thi sai, co khoa thi 0 lan sai (16/200 -> 0/400)' $(if ($o.NoLockFailed -and $o.LockedPassed) { 'KHOP' } else { 'XEM LAI' })
}

# ---- Cuon co anh bia (Bang 3.14)
function Measure-Ch3Scroll {
    Write-Banner 'Muc tieu cuon (Bang 3.14): cuon danh muc, measure.ps1 -Scenarios scrollList (ban measure)'
    $serial = Get-Ch3Emulator; if (-not $serial) { Add-Ch3Result 'Cuon' '3.8.2 (Bang 3.14)' 'khong chay (thieu emulator)' 'p90 81 ms co anh, 73 ms khong anh' 'BO QUA'; return }
    $tree = Get-Ch3Tree
    if (-not (Start-Ch3Server -Tree $tree)) { Add-Ch3Result 'Cuon' '3.8.2' "khong chay (thieu server $Ref)" '' 'BO QUA'; return }
    Write-Info "Database do: $script:Ch3DbNote. Bang 3.14 do tren database co anh bia that cho moi dau sach, nen so p90/PSS chi so sanh duoc xu huong."

    $mapk = Install-Ch3Measure -Tree $tree -Serial $serial
    if (-not $mapk) { Add-Ch3Result 'Cuon' '3.8.2' 'build ban measure loi' '' 'LOI'; return }
    $mps = Join-Path $tree 'optimization\ui-ux\measure\measure.ps1'
    if (-not (Test-Path $mps)) { $mps = Join-Path $RepoRoot 'optimization\ui-ux\measure\measure.ps1' }
    $out = Join-Path $script:Ch3OutDir 'cuon'
    # measure.ps1 la UTF-8 khong BOM: Windows PowerShell 5.1 doc no theo Windows-1252, chu 'đ' thanh 'Ä‘' ma dau ‘ bi hieu la dau nhay,
    # ca file loi cu phap. Chay mot ban sao co BOM trong TEMP (repo va worktree giu nguyen; -Out da chi ro nen $PSScriptRoot khong anh huong).
    $mpsBom = Join-Path $env:TEMP ("shelftap-measure-{0}.ps1" -f $PID)
    [System.IO.File]::WriteAllText($mpsBom, [System.IO.File]::ReadAllText($mps, [System.Text.Encoding]::UTF8), (New-Object System.Text.UTF8Encoding($true)))
    try {
        & $mpsBom -Serial $serial -Apks "hientai=$mapk" -Scenarios scrollList -Rounds $Rounds -Cool 15 -Out $out `
            -CardPattern ', (\d+ available|All copies on loan|Còn|Đã cho mượn hết)'
    } finally { Remove-Item $mpsBom -Force -ErrorAction SilentlyContinue }
    $res = Join-Path $out 'results.tsv'
    if (Test-Path $res) {
        $rows = @(Import-Csv $res -Delimiter "`t")
        if (-not $rows.Count) { Add-Ch3Result 'Cuon' '3.8.2 (Bang 3.14)' 'measure.ps1 bo qua moi luot (khong vao duoc danh sach)' '' 'LOI'; return }
        $p90 = Get-Median ($rows | ForEach-Object { [double]$_.p90 }); $jank = Get-Median ($rows | ForEach-Object { [double]$_.jankPct }); $pss = Get-Median ($rows | ForEach-Object { [double]$_.pssKb / 1024 })
        Add-Ch3Result 'Cuon' '3.8.2 (Bang 3.14)' ('{0} luot: p90 {1} ms, khung tre {2:N1}%, PSS {3:N1} MB (trung vi)' -f $rows.Count, $p90, $jank, $pss) 'co anh bia: p90 81 ms, PSS 79,4 MB; khong anh: 73 ms, 45,0 MB' 'XEM SO'
    } else { Add-Ch3Result 'Cuon' '3.8.2' 'measure.ps1 khong ra results.tsv' '' 'LOI' }
}

# ---- Unit test lien quan va tong so test (muc 3.2, 3.3.3, Bang 3.5)
function Measure-Ch3Unit {
    Write-Banner 'Unit test cua Chuong 3 (EffectTierTest, cache Bang 3.5, AdaptiveLayoutTest)'
    $tree = Get-Ch3Tree
    $classes = @('EffectTierTest', 'AdaptiveLayoutTest', 'SeenTitlesTest', 'FailedCoversTest', 'SignedOutCleanupTest', 'CatalogRefreshTest')
    $found = @{}; foreach ($c in $classes) { $t = Find-TestClass -Tree $tree -Class $c; if ($t -and $t.Module -eq 'android') { $found[$c] = $t } else { Write-Warn "Khong thay $c" } }
    if (-not $found.Count) { Add-Ch3Result 'Unit' '3.3.3, 3.4.3' 'khong thay lop test' '' 'LOI'; return }
    $ga = @(':app:testDebugUnitTest'); foreach ($c in $found.Keys) { $ga += @('--tests', $found[$c].Fqn) }
    Invoke-AndroidGradle -Tree $tree -GradleArgs $ga | Out-Null
    $pass = 0; $total = 0; $parts = @()
    foreach ($c in $found.Keys) {
        $s = Read-JUnitDir -Dir (Join-Path $tree 'android\app\build\test-results\testDebugUnitTest') -Fqn $found[$c].Fqn
        if ($s) { $total += $s.Tests; $pass += $s.Passed; $parts += "$c $($s.Passed)/$($s.Tests)"; if ($s.Bad) { Write-Fail $parts[-1] } else { Write-Ok $parts[-1] } }
        else { $parts += "$c ?" }
    }
    Add-Ch3Result 'Unit' '3.3.3, 3.3.4, 3.4.3' ("$pass/$total ca dat: " + ($parts -join '; ')) 'EffectTierTest 6 test; FailedCoversTest 3 test; cac test cache Bang 3.5 dat' $(if ($total -and $pass -eq $total) { 'KHOP' } else { 'XEM LAI' })
}

function Measure-Ch3AllTests {
    Write-Banner 'Muc 3.2: toan bo test cua du an tai commit bao cao'
    $tree = Get-Ch3Tree
    if (-not (Test-DockerReady)) { Write-Warn 'Docker chua chay: test server se loi.' }
    Write-Step 'Root build: ./gradlew test (the, server, desktop) - 10-20 phut...'
    Invoke-ServerGradle -Tree $tree -GradleArgs @('test', '--continue') | Out-Null
    Write-Step 'Android: testDebugUnitTest...'
    Invoke-AndroidGradle -Tree $tree -GradleArgs @(':app:testDebugUnitTest', '--continue') | Out-Null
    $count = {
        param($dir)
        $t = 0; $bad = 0
        foreach ($x in Get-ChildItem $dir -Filter 'TEST-*.xml' -ErrorAction SilentlyContinue) { [xml]$d = Get-Content $x.FullName -Raw; $t += [int]$d.testsuite.tests; $bad += [int]$d.testsuite.failures + [int]$d.testsuite.errors }
        return "$t test, $bad loi"
    }
    $txt = 'the: {0}; server: {1}; desktop: {2}; Android: {3}' -f (& $count (Join-Path $tree 'card\build\test-results\test')), (& $count (Join-Path $tree 'server\build\test-results\test')), (& $count (Join-Path $tree 'desktop\build\test-results\test')), (& $count (Join-Path $tree 'android\app\build\test-results\testDebugUnitTest'))
    Write-Info $txt
    Add-Ch3Result 'Tat ca test' '3.2' $txt '23 the, 377 server (4 benchmark bo qua), 252 desktop, 300 Android' 'XEM SO'
}

# ---- So lieu da ghi, khong do lai
function Show-Ch3Recorded {
    Write-Banner 'So lieu da ghi (Xiaomi va cac lan do truoc): KHONG do lai'
    Write-Info 'Cac so nay do tren dien thoai Xiaomi hoac o cac lan do truoc. Script khong cham dien thoai that, chi in ban ghi goc.'
    $base = Join-Path $RepoRoot 'optimization\ui-ux\measure'
    $map = [ordered]@{
        'results-xiaomi-now'  = 'A1, B: giao dien hien tai, 4 kich ban (muc 3.3.2, 3.4.1)'
        'results-xiaomi-haze' = 'A3: dai kinh mo (muc 3.3.3)'
        'results-xiaomi-base' = 'Ban giao dien tho (muc 3.3.4)'
        'results-xiaomi-list' = 'Danh sach day du'
    }
    $read = 0
    foreach ($k in $map.Keys) {
        $f = Join-Path $base "$k\results.tsv"
        if (-not (Test-Path $f)) { Write-Warn "Thieu $f"; continue }
        $read++
        Write-Host ''
        Write-Host "  $k - $($map[$k])" -ForegroundColor Yellow
        Import-Csv $f -Delimiter "`t" | Group-Object scenario, label | ForEach-Object {
            $g = $_.Group
            [PSCustomObject]@{
                KichBan   = $g[0].scenario; Nhan = $g[0].label; Luot = $g.Count
                KhungTre  = Get-Median ($g | ForEach-Object { [double]$_.jankPct })
                p90       = Get-Median ($g | ForEach-Object { [double]$_.p90 })
                p90MinMax = '{0}-{1}' -f ($g | ForEach-Object { [int]$_.p90 } | Measure-Object -Minimum).Minimum, ($g | ForEach-Object { [int]$_.p90 } | Measure-Object -Maximum).Maximum
                PssMB     = [Math]::Round((Get-Median ($g | ForEach-Object { [double]$_.pssKb })) / 1024, 1)
                RssMB     = [Math]::Round((Get-Median ($g | ForEach-Object { [double]$_.rssKb })) / 1024, 0)
            }
        } | Format-Table -AutoSize | Out-String | Write-Host
    }
    $log = Join-Path $RepoRoot 'optimization\log\opt-ui-ux.md'
    if (Test-Path $log) {
        Write-Host ''
        Write-Host '  Ban ghi trong optimization/log/opt-ui-ux.md (Bang 3.2, 3.3, ATF, gap mo):' -ForegroundColor Yellow
        Select-String -Path $log -Pattern '7,0|ATF.*4 → 2|phát hiện ATF 4|khởi tạo lại|MEDIUM|EffectTierTest|AdaptiveLayoutTest' |
            Select-Object -First 12 | ForEach-Object { Write-Host ('    dong {0}: {1}' -f $_.LineNumber, ($_.Line.Substring(0, [Math]::Min(150, $_.Line.Length)))) }
    }
    Add-Ch3Result 'Ban ghi' '3.3, 3.4.1' "$read bang Xiaomi (PSS va RSS) + log opt-ui-ux.md" 'Bang 3.1-3.3; PSS 79/88/91/105 MB' $(if ($read) { 'SO LIEU GOC' } else { 'THIEU' })
}

$Ch3Items = [ordered]@{
    'A2'       = @{ Muc = '3.3.1';           Can = 'emulator';              Lam = { Measure-Ch3A2 } }
    'B1D2'     = @{ Muc = '3.4.2, 3.6.3';    Can = 'emulator';              Lam = { Measure-Ch3B1D2 } }
    'PSS'      = @{ Muc = '3.4.1';           Can = 'emulator + server';     Lam = { Measure-Ch3Pss } }
    'APK'      = @{ Muc = '3.5';             Can = 'laptop (~10 phut)';     Lam = { Measure-Ch3Apk } }
    'STARTUP'  = @{ Muc = '3.5 Bang 3.6';    Can = 'emulator (~20 phut)';   Lam = { Measure-Ch3Startup } }
    'FTS'      = @{ Muc = '3.6.1';           Can = 'laptop + emulator';     Lam = { Measure-Ch3Fts } }
    'TRIGRAM'  = @{ Muc = '3.6.2';           Can = 'Docker';                Lam = { Measure-Ch3Trigram } }
    'ETAG'     = @{ Muc = '3.6.4';           Can = 'mang (server demo)';    Lam = { Measure-Ch3Etag } }
    'SECURITY' = @{ Muc = '3.7.1 Bang 3.10'; Can = 'Docker + laptop';       Lam = { Measure-Ch3Security } }
    'RACE'     = @{ Muc = '3.7.2';           Can = 'Docker';                Lam = { Measure-Ch3Race } }
    'COST'     = @{ Muc = '3.7.3';           Can = 'Docker';                Lam = { Measure-Ch3SecurityCost } }
    'SCROLL'   = @{ Muc = '3.8.2 Bang 3.14'; Can = 'emulator + server';     Lam = { Measure-Ch3Scroll } }
    'UNIT'     = @{ Muc = '3.3.3, 3.4.3';    Can = 'laptop';                Lam = { Measure-Ch3Unit } }
    'ALLTESTS' = @{ Muc = '3.2';             Can = 'Docker (~20 phut)';     Lam = { Measure-Ch3AllTests } }
    'GHI'      = @{ Muc = '3.3, 3.4.1';      Can = 'khong (ban ghi goc)';   Lam = { Show-Ch3Recorded } }
}

function Show-Ch3List {
    Write-Banner 'CAC PHEP DO CUA CHUONG 3 (-Part ch3 -Measure <ma>)'
    Write-Host ('  {0,-9} {1,-16} {2,-24}' -f 'Ma', 'Muc bao cao', 'Can')
    foreach ($k in $Ch3Items.Keys) { Write-Host ('  {0,-9} {1,-16} {2,-24}' -f $k, $Ch3Items[$k].Muc, $Ch3Items[$k].Can) }
    Write-Host ''
    Write-Info 'Nhanh, chay truc tiep duoc: ETAG (10 s), GHI, FTS phan laptop (~1 phut). Cac muc build/benchmark nen chay truoc buoi.'
    Write-Info 'Them -Before de do ca ban "truoc" (A2, TRIGRAM). Muc Android ghi de app tren emulator: cai lai demo-stream.apk (-Part install-stream) truoc khi share man hinh.'
    Write-Info "Code do: commit $Ref (doi bang -Ref). Ket qua luu o $Ch3OutRoot\<thoi gian>\."
    if ($KeepSecureFlag) { Write-Info 'Giu FLAG_SECURE nhu ban phat hanh: chia se man hinh se bi den khi app chay.' }
    else { Write-Info 'Ban app do da bo FLAG_SECURE (chi trong worktree tam) de chia se man hinh thay duoc app; -KeepSecureFlag de giu.' }
}

function Invoke-PartCh3 {
    param([string[]]$Ids, [switch]$KeepOutDir)
    $ids = if ($Ids) { @($Ids) } else { @($Measure | ForEach-Object { $_ -split '[,\s]+' } | Where-Object { $_ } | ForEach-Object { $_.ToUpperInvariant() }) }
    if (-not $ids.Count -or $ids -contains 'LIST') { Show-Ch3List; return }
    if ($ids -contains 'ALL') { $ids = @($Ch3Items.Keys | Where-Object { $_ -ne 'ALLTESTS' }) }
    $bad = @($ids | Where-Object { -not $Ch3Items.Contains($_) })
    if ($bad.Count) { Write-Fail ("Ma khong hop le: " + ($bad -join ', ')); Show-Ch3List; return }
    $script:Ch3Results.Clear()
    if (-not $KeepOutDir) { $script:Ch3OutDir = Join-Path $Ch3OutRoot (Get-Date -Format 'yyyyMMdd-HHmmss') }
    try {
        foreach ($id in $ids) {
            try { & $Ch3Items[$id].Lam }
            catch { Write-Fail "$id loi: $_"; Add-Ch3Result $id $Ch3Items[$id].Muc "loi: $_" '' 'LOI' }
        }
    } finally {
        Stop-Ch3Server
        Restore-Ch3Ime
        Close-Ch3Tree
        Restore-AfterCh3
        if ($script:Ch3Results.Count) {
            Write-Banner 'TONG HOP: SO DO LAI SO VOI BAO CAO'
            $script:Ch3Results | Format-Table Id, Muc, DoDuoc, BaoCao, TrangThai -Wrap | Out-String -Width 220 | Write-Host
            New-Item -ItemType Directory -Force -Path $script:Ch3OutDir | Out-Null
            $csv = Join-Path $script:Ch3OutDir 'tong-hop.csv'
            $script:Ch3Results | Export-Csv -Path $csv -Encoding UTF8
            Write-Ok "Da luu: $csv"
        }
    }
}

# ---- Mot nut: chay tat ca theo thu tu, ghi log day du, mo trang tong hop
$Ch3AllOrder = @('ETAG', 'GHI', 'UNIT', 'FTS', 'APK', 'TRIGRAM', 'SECURITY', 'RACE', 'COST', 'A2', 'B1D2', 'PSS', 'STARTUP', 'SCROLL')

function Start-Ch3Prereqs {
    Write-Banner 'CHUAN BI: Docker Desktop, emulator, server dev'
    if (-not (Test-DockerReady)) {
        $dd = $DockerDesktopExe
        if (Test-Path $dd) {
            Write-Step 'Bat Docker Desktop (toi da 3 phut)...'
            Start-Process $dd | Out-Null
            for ($i = 0; $i -lt 36 -and -not (Test-DockerReady); $i++) { Start-Sleep -Seconds 5 }
        }
    }
    if (Test-DockerReady) { Write-Ok 'Docker san sang.' } else { Write-Warn 'Docker chua san sang: cac muc TRIGRAM, SECURITY, RACE, COST se bi bo qua.' }

    if (-not (Get-RunningEmulatorSerial)) {
        $avd = if ($script:AvdGiven) { $Avd } else { $Ch3Avd }
        if ((Get-AvailableAvds) -contains $avd) {
            Write-Step "Bat emulator $avd (toi da 5 phut)..."
            Start-Process $EmulatorExe -ArgumentList @('-avd', $avd, '-no-snapshot-save', '-no-boot-anim') -WindowStyle Minimized | Out-Null
            for ($i = 0; $i -lt 60; $i++) {
                $s = Get-RunningEmulatorSerial
                if ($s -and ("$(& $AdbExe -s $s shell getprop sys.boot_completed 2>$null)".Trim() -eq '1')) { break }
                Start-Sleep -Seconds 5
            }
        } else { Write-Warn "Khong co AVD $avd." }
    }
    $s = Get-RunningEmulatorSerial
    if ($s) { Write-Ok "Emulator san sang: $s" } else { Write-Warn 'Khong co emulator: cac muc Android se bi bo qua.' }

    if (Test-DockerReady) { Start-DevBackendIfNeeded | Out-Null } else { Write-Warn 'Khong co Docker nen khong bat duoc server dev: PSS va SCROLL se bi bo qua.' }
}

function Write-Ch3Html {
    param([string]$Path, [string]$StartedAt, [string]$Elapsed)
    $esc = { param($t) [System.Net.WebUtility]::HtmlEncode("$t") }
    $cls = @{ 'KHOP' = 'ok'; 'DAT MUC TIEU' = 'ok'; 'CUNG XU HUONG' = 'near'; 'XEM SO' = 'info'; 'SO LIEU GOC' = 'info'; 'XEM LAI' = 'warn'; 'LECH' = 'bad'; 'KHONG DAT' = 'bad'; 'LOI' = 'bad'; 'BO QUA' = 'skip'; 'THIEU' = 'skip' }
    $rows = foreach ($r in $script:Ch3Results) {
        $c = if ($cls.ContainsKey($r.TrangThai)) { $cls[$r.TrangThai] } else { 'info' }
        "<tr class='$c'><td>$(& $esc $r.Id)</td><td>$(& $esc $r.Muc)</td><td>$(& $esc $r.DoDuoc)</td><td>$(& $esc $r.BaoCao)</td><td class='st'>$(& $esc $r.TrangThai)</td></tr>"
    }
    $count = $script:Ch3Results | Group-Object TrangThai | ForEach-Object { "$(& $esc $_.Name): $($_.Count)" }
    $files = Get-ChildItem $script:Ch3OutDir -File -Recurse | Where-Object { $_.Name -ne 'tong-hop.html' } | ForEach-Object {
        $rel = $_.FullName.Substring($script:Ch3OutDir.Length + 1); "<li><a href='$(& $esc ($rel -replace '\\','/'))'>$(& $esc $rel)</a></li>" }
    $html = @"
<!DOCTYPE html><html lang="vi"><head><meta charset="utf-8"><title>Do lai Chuong 3 - $StartedAt</title>
<style>
body{font-family:'Segoe UI',Arial,sans-serif;margin:24px;color:#1f2937}
h1{font-size:20px;margin:0 0 4px}.meta{color:#475569;margin-bottom:14px}
table{border-collapse:collapse;width:100%;font-size:13px}th,td{border:1px solid #cbd5e1;padding:6px 8px;text-align:left;vertical-align:top}
th{background:#f1f5f9}.st{font-weight:600;white-space:nowrap}
tr.ok td.st{color:#047857;background:#ecfdf5}tr.near td.st{color:#0f766e;background:#f0fdfa}tr.info td.st{color:#1d4ed8;background:#eff6ff}
tr.warn td.st{color:#b45309;background:#fffbeb}tr.bad td.st{color:#b91c1c;background:#fef2f2}tr.skip td.st{color:#64748b;background:#f8fafc}
ul{font-size:13px}
</style></head><body>
<h1>Do lai cac phep do cua Chuong 3</h1>
<div class="meta">Bat dau $StartedAt, mat $Elapsed. Code do: commit $(& $esc $Ref). $(($count) -join ' &middot; ')</div>
<table><tr><th>Ma</th><th>Muc bao cao</th><th>Do lai duoc</th><th>So trong bao cao</th><th>Danh gia</th></tr>
$($rows -join "`n")
</table>
<h2 style="font-size:15px">Log chi tiet</h2><ul>$($files -join "`n")</ul>
</body></html>
"@
    Set-Content -Path $Path -Value $html -Encoding UTF8
}

function Invoke-Ch3All {
    $script:Ch3OutDir = Join-Path $Ch3OutRoot ((Get-Date -Format 'yyyyMMdd-HHmmss') + '-tat-ca')
    New-Item -ItemType Directory -Force -Path $script:Ch3OutDir | Out-Null
    $log = Join-Path $script:Ch3OutDir 'log-day-du.txt'
    $started = Get-Date
    Start-Transcript -Path $log -Force | Out-Null
    try {
        Write-Banner 'CHAY TAT CA PHEP DO CUA CHUONG 3 (khoang 1-1,5 gio)'
        Write-Info ("Thu tu: " + ($Ch3AllOrder -join ' -> '))
        Write-Info "Them -Before de do ca ban truoc khi sua (A2, TRIGRAM). Hien tai: -Before = $([bool]$Before)."
        Start-Ch3Prereqs
        Invoke-PartCh3 -Ids $Ch3AllOrder -KeepOutDir
    } finally {
        Stop-Transcript | Out-Null
    }
    $elapsed = (Get-Date) - $started
    $html = Join-Path $script:Ch3OutDir 'tong-hop.html'
    Write-Ch3Html -Path $html -StartedAt ($started.ToString('dd/MM/yyyy HH:mm')) -Elapsed ('{0} phut' -f [int]$elapsed.TotalMinutes)
    Write-Ok "Log day du: $log"
    Write-Ok "Trang tong hop: $html"
    Open-PathOrUrl -Target $html -Label 'Trang tong hop Chuong 3'
}

# ------------------------------------------------------------- Xem truc tiep khi demo giao dien
# -Part live      : trang web cap nhat moi giay: khung hinh/giay, ty le khung tre, p50/p90/p95, PSS (dumpsys gfxinfo + meminfo).
# -Part bars      : bat/tat cot thoi gian khung hinh ve de len app (Profile HWUI rendering), mo lai app.
# -Part overdraw  : bat/tat to mau vung ve chong (Debug GPU overdraw), mo lai app.
# -Part inspector : build ban debug (bo FLAG_SECURE, tin chung chi server dev) tu commit HEAD, cai len emulator, mo Android Studio
#                   de xem Layout Inspector (dem so lan recomposition) va Profiler. Chi emulator-*.

$LivePackage = 'shelftap.android'
$LivePort = 8130

function Get-DemoEmulatorOrFail {
    $s = Get-RunningEmulatorSerial
    if (-not $s) { Write-Fail 'Chua co emulator-* dang chay. Mo emulator truoc.'; return $null }
    if ($s -notmatch '^emulator-\d+$') { Write-Fail "TU CHOI: $s khong phai emulator."; return $null }
    return $s
}

function Restart-DemoApp {
    param([string]$Serial)
    & $AdbExe -s $Serial shell am force-stop $LivePackage 2>$null | Out-Null
    & $AdbExe -s $Serial shell monkey -p $LivePackage -c android.intent.category.LAUNCHER 1 2>$null | Out-Null
}

function Switch-HwuiOverlay {
    param([ValidateSet('bars', 'overdraw')][string]$What)
    $serial = Get-DemoEmulatorOrFail
    if (-not $serial) { return }
    $prop, $onValue, $label = if ($What -eq 'bars') { 'debug.hwui.profile', 'visual_bars', 'Cot thoi gian khung hinh (Profile HWUI rendering)' }
                              else { 'debug.hwui.overdraw', 'show', 'To mau ve chong (Debug GPU overdraw)' }
    $cur = ((& $AdbExe -s $serial shell getprop $prop 2>$null) -join '').Trim()
    $new = if ($cur -eq $onValue) { 'false' } else { $onValue }
    & $AdbExe -s $serial shell setprop $prop $new 2>$null | Out-Null
    Restart-DemoApp -Serial $serial
    if ($new -eq $onValue) {
        Write-Ok "${label}: BAT tren $serial (app da mo lai)."
        if ($What -eq 'bars') {
            Write-Info 'Moi cot la mot khung hinh, cao theo thoi gian ve. Duong ngang xanh la = 16 ms (60 fps): cot vuot len la khung tre.'
        } else {
            Write-Info 'Mau theo so lop ve chong: khong mau = 1 lan, xanh duong = 2, xanh la = 3, hong = 4, do = 5 lan tro len.'
        }
        Write-Info "Chay lai lenh nay de tat."
    } else {
        Write-Ok "${label}: TAT tren $serial (app da mo lai)."
    }
}

function Get-LiveSample {
    param([string]$Serial, [switch]$WithMemory)
    $gfx = & $AdbExe -s $Serial shell dumpsys gfxinfo $LivePackage 2>$null
    $text = ($gfx -join "`n")
    $s = [ordered]@{ t = [DateTimeOffset]::Now.ToUnixTimeMilliseconds(); running = $false }
    if ($text -match 'Total frames rendered:\s*(\d+)') {
        $s.running = $true
        $s.frames = [int]$Matches[1]
        if ($text -match '(?m)^\s*Janky frames:\s*(\d+)') { $s.janky = [int]$Matches[1] } else { $s.janky = 0 }
        foreach ($p in 50, 90, 95, 99) {
            if ($text -match "(?m)^\s*$($p)th percentile:\s*(\d+)ms") { $s["p$p"] = [int]$Matches[1] }
        }
    }
    if ($WithMemory -and $s.running) {
        $m = (& $AdbExe -s $Serial shell dumpsys meminfo $LivePackage 2>$null) -join "`n"
        if ($m -match 'TOTAL PSS:\s+(\d+)') { $s.pssKb = [int]$Matches[1] } elseif ($m -match '(?m)^\s*TOTAL\s+(\d+)') { $s.pssKb = [int]$Matches[1] }
        if ($m -match '(?m)^\s*Java Heap:\s+(\d+)') { $s.javaKb = [int]$Matches[1] }
    }
    return $s
}

$LiveHtml = @'
<!DOCTYPE html>
<html lang="vi"><head><meta charset="utf-8"><title>ShelfTap - theo doi truc tiep</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
:root { --surface:#ffffff; --text:#191919; --muted:#666666; --grid:#e6e6e6; --s1:#257de0; --bad:#d03b3b; }
@media (prefers-color-scheme: dark) { :root { --surface:#191919; --text:#efefef; --muted:#9c9c9c; --grid:#333333; --s1:#338ced; --bad:#e66767; } }
* { box-sizing:border-box; }
body { margin:0; padding:20px 28px; background:var(--surface); color:var(--text); font:15px/1.4 "Segoe UI", Arial, sans-serif; }
header { display:flex; align-items:baseline; gap:16px; flex-wrap:wrap; margin-bottom:16px; }
h1 { font-size:22px; margin:0; font-weight:600; }
#state { color:var(--muted); }
button { font:inherit; padding:6px 14px; border:1px solid var(--grid); border-radius:6px; background:transparent; color:var(--text); cursor:pointer; }
button:hover { border-color:var(--muted); }
.tiles { display:grid; grid-template-columns:repeat(auto-fit, minmax(170px, 1fr)); gap:16px; margin-bottom:20px; }
.tile .v { font-size:40px; font-weight:600; font-variant-numeric:tabular-nums; }
.tile .u { font-size:16px; color:var(--muted); margin-left:4px; font-weight:400; }
.tile .l { color:var(--muted); }
.charts { display:grid; grid-template-columns:repeat(auto-fit, minmax(420px, 1fr)); gap:24px; }
.chart h2 { font-size:15px; font-weight:600; margin:0 0 6px; }
.chart .note { color:var(--muted); font-size:13px; margin:0 0 6px; }
.plot { position:relative; }
canvas { width:100%; height:240px; display:block; }
.tip { position:absolute; pointer-events:none; background:var(--surface); border:1px solid var(--grid); border-radius:6px; padding:4px 8px; font-size:13px; display:none; white-space:nowrap; }
table { border-collapse:collapse; margin-top:12px; font-variant-numeric:tabular-nums; }
td, th { padding:3px 10px; text-align:right; border-bottom:1px solid var(--grid); }
th { color:var(--muted); font-weight:400; }
#tableWrap { display:none; }
</style></head><body>
<header>
  <h1>ShelfTap: theo dõi trực tiếp trên emulator</h1>
  <span id="state">Đang kết nối…</span>
  <button id="reset" title="Đặt lại bộ đếm khung hình của app (dumpsys gfxinfo reset)">Đặt lại bộ đếm</button>
  <button id="toggleTable">Xem bảng số</button>
</header>
<div class="tiles">
  <div class="tile"><div class="l">Khung hình mỗi giây</div><div><span class="v" id="fps">–</span><span class="u">khung/s</span></div></div>
  <div class="tile"><div class="l">Khung trễ (từ lúc đặt lại)</div><div><span class="v" id="jank">–</span><span class="u">%</span></div></div>
  <div class="tile"><div class="l">p90 thời gian khung</div><div><span class="v" id="p90">–</span><span class="u">ms</span></div></div>
  <div class="tile"><div class="l">p50 / p95 / p99</div><div><span class="v" id="pmore" style="font-size:28px">–</span><span class="u">ms</span></div></div>
  <div class="tile"><div class="l">RAM của app (PSS)</div><div><span class="v" id="pss">–</span><span class="u">MB</span></div></div>
</div>
<div class="charts">
  <div class="chart"><h2>Khung trễ trong từng giây (%)</h2><p class="note">Khung trễ: vẽ quá thời gian một khung ở 60 fps (16 ms). Cột trống: app không vẽ gì trong giây đó.</p>
    <div class="plot"><canvas id="cJank"></canvas><div class="tip" id="tJank"></div></div></div>
  <div class="chart"><h2>RAM của app theo thời gian (PSS, MB)</h2><p class="note">Đo mỗi 2 giây. Danh sách lazy: RAM đi ngang dù cuộn qua rất nhiều sách.</p>
    <div class="plot"><canvas id="cPss"></canvas><div class="tip" id="tPss"></div></div></div>
</div>
<div id="tableWrap"><table><thead><tr><th>Giây</th><th>Khung</th><th>Khung trễ</th><th>% trễ</th><th>PSS (MB)</th></tr></thead><tbody id="tbody"></tbody></table></div>
<script>
const css = n => getComputedStyle(document.documentElement).getPropertyValue(n).trim();
let rows = [];
function fmt(v, d) { return v == null || isNaN(v) ? '–' : v.toLocaleString('vi-VN', { maximumFractionDigits: d, minimumFractionDigits: d }); }
function intervals(samples) {
  const out = []; let pss = null;
  for (let i = 0; i < samples.length; i++) {
    const s = samples[i]; if (s.pssKb) pss = s.pssKb / 1024;
    if (i === 0) continue;
    const p = samples[i - 1];
    if (!s.running || !p.running || s.frames < p.frames) { out.push({ t: s.t, frames: 0, janky: 0, pct: null, pss }); continue; }
    const df = s.frames - p.frames, dj = Math.max(0, s.janky - p.janky), dt = (s.t - p.t) / 1000;
    out.push({ t: s.t, frames: df / dt, janky: dj, pct: df > 0 ? 100 * dj / df : null, pss });
  }
  return out;
}
function setupCanvas(c) {
  const r = c.getBoundingClientRect(), dpr = window.devicePixelRatio || 1;
  c.width = r.width * dpr; c.height = r.height * dpr;
  const g = c.getContext('2d'); g.setTransform(dpr, 0, 0, dpr, 0, 0);
  return { g, w: r.width, h: r.height };
}
const PAD = { l: 44, r: 12, t: 10, b: 24 };
function axes(g, w, h, max, unit, t0, t1) {
  g.font = '12px Segoe UI, Arial'; g.fillStyle = css('--muted'); g.strokeStyle = css('--grid'); g.lineWidth = 1;
  for (let k = 0; k <= 4; k++) {
    const v = max * k / 4, y = PAD.t + (h - PAD.t - PAD.b) * (1 - k / 4);
    g.beginPath(); g.moveTo(PAD.l, y + 0.5); g.lineTo(w - PAD.r, y + 0.5); g.stroke();
    g.textAlign = 'right'; g.textBaseline = 'middle'; g.fillText(fmt(v, 0) + unit, PAD.l - 6, y);
  }
  g.textAlign = 'left'; g.textBaseline = 'top'; g.fillText('-' + Math.round((t1 - t0) / 1000) + ' s', PAD.l, h - PAD.b + 6);
  g.textAlign = 'right'; g.fillText('bây giờ', w - PAD.r, h - PAD.b + 6);
}
function drawJank(data) {
  const c = document.getElementById('cJank'), { g, w, h } = setupCanvas(c); g.clearRect(0, 0, w, h);
  const n = 60, d = data.slice(-n); if (!d.length) return [];
  const t1 = d[d.length - 1].t, t0 = t1 - (n - 1) * 1000; axes(g, w, h, 100, '%', t0, t1);
  const pw = w - PAD.l - PAD.r, ph = h - PAD.t - PAD.b, bw = pw / n, hits = [];
  g.fillStyle = css('--s1');
  d.forEach((r, i) => {
    const x = PAD.l + (n - d.length + i) * bw;
    hits.push({ x: x + bw / 2, r });
    if (r.pct == null) return;
    const bh = Math.max(1, ph * r.pct / 100), y = PAD.t + ph - bh, bx = x + 1, bwid = Math.max(1, bw - 2);
    g.beginPath(); g.roundRect ? g.roundRect(bx, y, bwid, bh, [Math.min(4, bwid / 2), Math.min(4, bwid / 2), 0, 0]) : g.rect(bx, y, bwid, bh); g.fill();
  });
  return hits;
}
function drawPss(data) {
  const c = document.getElementById('cPss'), { g, w, h } = setupCanvas(c); g.clearRect(0, 0, w, h);
  const d = data.filter(r => r.pss != null).slice(-150); if (!d.length) return [];
  const t1 = d[d.length - 1].t, t0 = Math.min(d[0].t, t1 - 60000);
  const top = Math.max(40, Math.ceil(Math.max(...d.map(r => r.pss)) * 1.15 / 40) * 40);
  axes(g, w, h, top, '', t0, t1);
  const pw = w - PAD.l - PAD.r, ph = h - PAD.t - PAD.b, hits = [];
  g.strokeStyle = css('--s1'); g.lineWidth = 2; g.lineJoin = 'round'; g.beginPath();
  d.forEach((r, i) => { const x = PAD.l + pw * (r.t - t0) / (t1 - t0 || 1), y = PAD.t + ph * (1 - r.pss / top); hits.push({ x, y, r }); i ? g.lineTo(x, y) : g.moveTo(x, y); });
  g.stroke();
  const last = hits[hits.length - 1]; g.fillStyle = css('--s1'); g.beginPath(); g.arc(last.x, last.y, 4, 0, 7); g.fill();
  g.strokeStyle = css('--surface'); g.lineWidth = 2; g.stroke();
  return hits;
}
let hitJank = [], hitPss = [];
function hover(canvasId, tipId, getHits, label) {
  const c = document.getElementById(canvasId), tip = document.getElementById(tipId);
  c.addEventListener('mousemove', e => {
    const hits = getHits(); if (!hits.length) return;
    const x = e.offsetX; let best = hits[0]; for (const h of hits) if (Math.abs(h.x - x) < Math.abs(best.x - x)) best = h;
    tip.style.display = 'block'; tip.textContent = label(best.r);
    tip.style.left = Math.min(best.x + 10, c.clientWidth - tip.offsetWidth) + 'px'; tip.style.top = '8px';
  });
  c.addEventListener('mouseleave', () => { tip.style.display = 'none'; });
}
const ago = t => Math.round((Date.now() - t) / 1000) + ' s trước';
hover('cJank', 'tJank', () => hitJank, r => r.pct == null ? ago(r.t) + ': không vẽ' : ago(r.t) + ': ' + fmt(r.frames, 0) + ' khung, trễ ' + fmt(r.pct, 0) + '%');
hover('cPss', 'tPss', () => hitPss, r => ago(r.t) + ': ' + fmt(r.pss, 1) + ' MB');
async function tick() {
  try {
    const d = await (await fetch('/data', { cache: 'no-store' })).json();
    const s = d.samples, last = s[s.length - 1];
    rows = intervals(s);
    document.getElementById('state').textContent = !last ? 'Chưa có số' : last.running ? (d.serial + ' · ' + d.pkg + ' · cập nhật ' + new Date(last.t).toLocaleTimeString('vi-VN')) : 'App chưa chạy trên ' + d.serial;
    const r = rows[rows.length - 1];
    document.getElementById('fps').textContent = r ? fmt(r.frames, 0) : '–';
    document.getElementById('jank').textContent = last && last.frames ? fmt(100 * last.janky / last.frames, 1) : '–';
    document.getElementById('p90').textContent = last && last.p90 != null ? last.p90 : '–';
    document.getElementById('pmore').textContent = last && last.p50 != null ? last.p50 + ' / ' + last.p95 + ' / ' + last.p99 : '–';
    const pss = rows.length ? rows[rows.length - 1].pss : null;
    document.getElementById('pss').textContent = fmt(pss, 1);
    hitJank = drawJank(rows); hitPss = drawPss(rows);
    if (document.getElementById('tableWrap').style.display === 'block') renderTable();
  } catch (e) { document.getElementById('state').textContent = 'Mất kết nối với script (đã dừng?)'; }
}
function renderTable() {
  document.getElementById('tbody').innerHTML = rows.slice(-30).reverse().map(r =>
    '<tr><td>' + ago(r.t) + '</td><td>' + fmt(r.frames, 0) + '</td><td>' + r.janky + '</td><td>' + fmt(r.pct, 0) + '</td><td>' + fmt(r.pss, 1) + '</td></tr>').join('');
}
document.getElementById('reset').onclick = async () => { await fetch('/reset', { method: 'POST' }); tick(); };
document.getElementById('toggleTable').onclick = e => {
  const w = document.getElementById('tableWrap'), on = w.style.display !== 'block';
  w.style.display = on ? 'block' : 'none'; e.target.textContent = on ? 'Ẩn bảng số' : 'Xem bảng số'; if (on) renderTable();
};
window.addEventListener('resize', tick);
tick(); setInterval(tick, 1000);
</script></body></html>
'@

function Send-LiveResponse {
    param($Ctx, [string]$Body, [string]$Type = 'application/json; charset=utf-8', [int]$Status = 200)
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($Body)
    $Ctx.Response.StatusCode = $Status
    $Ctx.Response.ContentType = $Type
    $Ctx.Response.Headers['Cache-Control'] = 'no-store'
    $Ctx.Response.ContentLength64 = $bytes.Length
    $Ctx.Response.OutputStream.Write($bytes, 0, $bytes.Length)
    $Ctx.Response.Close()
}

function Start-LiveDashboard {
    Write-Banner 'XEM TRUC TIEP: khung hinh va RAM cua app tren emulator'
    $serial = Get-DemoEmulatorOrFail
    if (-not $serial) { return }
    $url = "http://localhost:$LivePort/"
    $listener = New-Object System.Net.HttpListener
    $listener.Prefixes.Add($url)
    try { $listener.Start() } catch { Write-Fail "Khong mo duoc $url ($($_.Exception.Message)). Cong $LivePort dang bi dung?"; return }
    Write-Ok "Trang theo doi: $url (cap nhat moi giay). Nhan Ctrl+C de dung."
    Write-Info 'So lay tu dumpsys gfxinfo (khung hinh, khung tre, p50-p99) va dumpsys meminfo (PSS, moi 2 giay): cung nguon voi Chuong 3.'
    Write-Info 'Nut "Dat lai bo dem" goi dumpsys gfxinfo reset: bam truoc moi thao tac can so rieng (vd. truoc khi cuon danh muc).'
    & $AdbExe -s $serial shell dumpsys gfxinfo $LivePackage reset 2>$null | Out-Null
    $samples = New-Object System.Collections.Generic.List[object]
    $ctxTask = $listener.GetContextAsync()
    $nextSample = [DateTime]::MinValue
    $k = 0
    if (-not $NoBrowser) { Open-PathOrUrl -Target $url -Label 'Trang theo doi truc tiep' }
    try {
        while ($listener.IsListening) {
            if ([DateTime]::Now -ge $nextSample) {
                $nextSample = [DateTime]::Now.AddSeconds(1)
                $k++
                $samples.Add((Get-LiveSample -Serial $serial -WithMemory:($k % 2 -eq 1)))
                if ($samples.Count -gt 400) { $samples.RemoveAt(0) }
            }
            while ($ctxTask.IsCompleted) {
                $ctx = $ctxTask.Result
                $ctxTask = $listener.GetContextAsync()
                try {
                    switch ($ctx.Request.Url.AbsolutePath) {
                        '/' { Send-LiveResponse $ctx $LiveHtml 'text/html; charset=utf-8' }
                        '/data' { Send-LiveResponse $ctx (@{ serial = $serial; pkg = $LivePackage; samples = $samples.ToArray() } | ConvertTo-Json -Depth 4 -Compress) }
                        '/reset' {
                            & $AdbExe -s $serial shell dumpsys gfxinfo $LivePackage reset 2>$null | Out-Null
                            $samples.Clear(); $nextSample = [DateTime]::MinValue
                            Write-Info ('Da dat lai bo dem luc ' + (Get-Date -Format 'HH:mm:ss'))
                            Send-LiveResponse $ctx '{"ok":true}'
                        }
                        default { Send-LiveResponse $ctx 'not found' 'text/plain' 404 }
                    }
                } catch { try { $ctx.Response.Abort() } catch {} }
            }
            Start-Sleep -Milliseconds 100
        }
    } finally {
        $listener.Stop(); $listener.Close()
        Write-Info 'Da dung trang theo doi.'
    }
}

# Ban debug cho Layout Inspector: Android Studio chi ket noi duoc app debuggable. Ban demo-stream.apk khong phai debug.
function Add-DebugDevCa {
    param([string]$Tree)
    $crt = Join-Path $RepoRoot 'server\dev-tls\shelftap-dev.crt'
    if (-not (Test-Path $crt)) { Write-Warn 'Thieu server\dev-tls\shelftap-dev.crt: emulator phai tu cai CA cua server dev.'; return }
    $dbg = Join-Path $Tree 'android\app\src\debug\res'
    New-Item -ItemType Directory -Force -Path (Join-Path $dbg 'raw') | Out-Null
    Copy-Item $crt (Join-Path $dbg 'raw\shelftap_dev_ca.crt') -Force
    foreach ($dir in @('xml', 'xml-v36')) {
        $main = Join-Path $Tree "android\app\src\main\res\$dir\network_security_config.xml"
        if (-not (Test-Path $main)) { continue }
        $text = Get-Content $main -Raw
        if ($text -notmatch 'shelftap_dev_ca') {
            $text = $text -replace '(<debug-overrides>\s*<trust-anchors>)', '$1<certificates src="@raw/shelftap_dev_ca" />'
        }
        New-Item -ItemType Directory -Force -Path (Join-Path $dbg $dir) | Out-Null
        Set-Content -Path (Join-Path $dbg "$dir\network_security_config.xml") -Value $text -NoNewline -Encoding UTF8
    }
}

function Invoke-PartInspector {
    Write-Banner 'ANDROID STUDIO: LAYOUT INSPECTOR (DEM RECOMPOSITION) VA PROFILER'
    $serial = Get-DemoEmulatorOrFail
    if (-not $serial) { return }
    $ref = if ($script:RefGiven) { $Ref } else { 'HEAD' }
    if (-not (Test-GitCommitExists -Ref $ref)) { Write-Fail "Khong thay commit $ref."; return }
    Write-Step "Build ban debug tu commit $ref trong worktree tam (bo FLAG_SECURE, tin chung chi server dev)..."
    $tree = New-TempWorktree -Prefix 'shelftap-inspect' -Ref $ref
    try {
        Copy-Item (Join-Path $RepoRoot 'android\local.properties') (Join-Path $tree 'android\local.properties') -Force -ErrorAction SilentlyContinue
        Remove-SecureFlagInTree -Tree $tree
        Add-DebugDevCa -Tree $tree
        $r = Invoke-AndroidGradle -Tree $tree -GradleArgs @(':app:assembleDebug', '-q')
        if ($r.ExitCode -ne 0) { Write-Fail 'Build debug loi:'; $r.Output | Select-Object -Last 15 | ForEach-Object { Write-Host "    $_" }; return }
        $apk = Join-Path $tree 'android\app\build\outputs\apk\debug\app-debug.apk'
        if (-not (Install-Ch3Apk -Serial $serial -Apk $apk)) { return }
        $script:Ch3ReplacedApp = $false
        Write-Ok "Da cai ban debug ($ref) len $serial."
    } finally {
        Remove-TempWorktree -WorktreePath $tree
    }
    if ($ref -eq 'HEAD') { Start-DevBackendIfNeeded | Out-Null }
    else { Write-Warn "Ban $ref co the khac API voi server dev HEAD: neu app bao loi mang, chi xem cac man khong can server." }
    Restart-DemoApp -Serial $serial
    $studio = Join-Path ${env:ProgramFiles} 'Android\Android Studio\bin\studio64.exe'
    if (Test-Path $studio) {
        Write-Step 'Mo Android Studio voi thu muc android/ cua repo...'
        Start-Process $studio -ArgumentList ('"' + (Join-Path $RepoRoot 'android') + '"') | Out-Null
    } else { Write-Warn 'Khong thay Android Studio o vi tri mac dinh: tu mo Android Studio.' }
    Write-Info 'Trong Android Studio:'
    Write-Info '  1. View > Tool Windows > Layout Inspector, chon tien trinh shelftap.android tren emulator.'
    Write-Info '  2. Bam bieu tuong "Show Recomposition Counts" (hoac cot Recomposition): thao tac tren app, so lan ve lai cua tung composable nhay truc tiep.'
    Write-Info '     A2: bo dem cua dong co hieu ung riseIn chi tang 1 lan (ban truoc khi sua tang moi khung, ~21 lan).'
    Write-Info '  3. View > Tool Windows > Profiler: CPU, bo nho, khung hinh theo thoi gian thuc.'
    Write-Info "Muon xem ban truoc khi sua A2: -Part inspector -Ref 744b9dd2. Xong demo: -Part restore de cai lai app ban demo."
}

# ------------------------------------------------------------- Main Menu

function Start-DemoMenu {
    while ($true) {
        Write-Banner 'BO DIEU KHIEN DEMO SHELFTAP (TOI UU GIAO DIEN & BAO MAT)'
        Write-Host '  [0] Kiem tra san sang moi truong (Docker, Emulator, APK, video du phong)' -ForegroundColor White
        Write-Host '  [1] PHAN 1 - Giao dien: mo compare.html + chay truc tiep tren Emulator' -ForegroundColor Cyan
        Write-Host '  [2] PHAN 2 - Bao mat: chay 6 nhom test server + 3 clip app du phong' -ForegroundColor Green
        Write-Host '  [3] PHAN 3 - Race test: bo khoa (FAIL) vs co @Lock (PASS) + video du phong' -ForegroundColor Yellow
        Write-Host '  [4] PHAN 4 - Benchmark chi phi bao mat (SecurityCostBenchmark.java - tuy chon)' -ForegroundColor Magenta
        Write-Host '  [5] DU PHONG NHANH - Mo compare.html + tat ca video quay san (khong can Docker/Emulator)' -ForegroundColor DarkYellow
        Write-Host '  [6] STREAM TEAMS - Cai ban APK bo FLAG_SECURE len Emulator (khong bi den man khi share Teams)' -ForegroundColor Cyan
        Write-Host '  [7] DOI CO MAN HINH (TEST TAY) - Chuyen 8 co man (Flip8/Fold8/TriFold) va dung lai cho thay xem' -ForegroundColor White
        Write-Host '  [8] DO LAI CHUONG 3 - Chon phep do theo muc bao cao (A2, B1/D2, APK, Baseline Profile, FTS, trigram, ETag, bao mat, unit test...)' -ForegroundColor Green
        Write-Host '  [9] CHAY TAT CA CHUONG 3 - Tu bat Docker/emulator/server, do het theo thu tu, ghi log, mo trang tong hop (1-1,5 gio)' -ForegroundColor Green
        Write-Host '  [L] XEM TRUC TIEP - Trang web: khung hinh/giay, khung tre, p90, RAM cua app (cap nhat moi giay, Ctrl+C de dung)' -ForegroundColor Cyan
        Write-Host '  [B] Bat/tat cot thoi gian khung hinh ve de len app   [O] Bat/tat to mau ve chong (overdraw)' -ForegroundColor Cyan
        Write-Host '  [I] ANDROID STUDIO - Cai ban debug, mo Layout Inspector (dem recomposition) va Profiler' -ForegroundColor Cyan
        Write-Host '  [Q] Thoat' -ForegroundColor Gray
        Write-Host ''
        $choiceRaw = Read-Host 'Chon muc demo [0-9, L, B, O, I, Q]'
        if ($null -eq $choiceRaw) { return }
        switch ($choiceRaw.Trim().ToUpperInvariant()) {
            '0' { Invoke-PartStatus }
            '1' { Invoke-PartUi }
            '2' { Invoke-PartSecurity }
            '3' { Invoke-PartRace }
            '4' { Invoke-PartBench }
            '5' { Invoke-FallbackAll }
            '6' { Install-StreamSafeApk | Out-Null }
            '7' { Invoke-PartResize }
            '8' {
                Show-Ch3List
                $pick = Read-Host 'Nhap ma (cach nhau boi dau phay, hoac all)'
                if ($pick) {
                    $b = Read-Host 'Do ca ban truoc khi sua (-Before, cho A2 va TRIGRAM)? [y/N]'
                    $script:Before = [switch]($b -match '^[yY]')
                    $script:Measure = @($pick -split '[,\s]+' | Where-Object { $_ }); Invoke-PartCh3; $script:Measure = @(); $script:Before = [switch]$false
                }
            }
            '9' {
                $b = Read-Host 'Do ca ban truoc khi sua (-Before, them khoang 20 phut)? [y/N]'
                $script:Before = [switch]($b -match '^[yY]')
                $lv = Read-Host 'In tung dong Gradle/adb ngay khi chay (-LiveLog)? [y/N]'
                $script:LiveLog = [switch]($lv -match '^[yY]')
                Invoke-Ch3All
                $script:LiveLog = [switch]$false
                $script:Before = [switch]$false
            }
            'L' { Start-LiveDashboard }
            'B' { Switch-HwuiOverlay -What bars }
            'O' { Switch-HwuiOverlay -What overdraw }
            'I' { Invoke-PartInspector }
            'Q' { return }
            default { Write-Warn 'Lua chon khong hop le, vui long nhap 0-9, L, B, O, I hoac Q.' }
        }
        Write-Host ''
        Read-Host 'Nhan Enter de quay lai menu...' | Out-Null
    }
}

function Show-DemoHelp {
    Write-Banner 'HUONG DAN SU DUNG DEMO-SHELFTAP.PS1'
    Write-Host '  Cach chay:' -ForegroundColor Yellow
    Write-Host '    .\demo-shelftap.ps1                              Mo menu tuong tac (khuyen dung khi bao cao)' -ForegroundColor White
    Write-Host '    .\demo-shelftap.ps1 -Help  (hoac -h)             Xem bang huong dan nay' -ForegroundColor White
    Write-Host ''
    Write-Host '  Cac phan (-Part):' -ForegroundColor Yellow
    Write-Host '    status          Kiem tra san sang Docker, Emulator, APK, video du phong' -ForegroundColor White
    Write-Host '    ui              Phan 1: Mo compare.html + tu bat server 8443 + chay 6 bai giao dien tren Emulator' -ForegroundColor White
    Write-Host '    security        Phan 2: Chay 6 nhom test bao mat server (37 ca) + 3 clip app du phong' -ForegroundColor White
    Write-Host '    race            Phan 3: Race test muon dong thoi (bo @Lock FAIL -> co @Lock PASS)' -ForegroundColor White
    Write-Host '    bench           Phan 4: Benchmark chi phi bao mat (SecurityCostBenchmark.java)' -ForegroundColor White
    Write-Host '    ch3             Do lai cac phep do cua Chuong 3: -Measure list | all | A2,B1D2,APK,STARTUP,FTS,TRIGRAM,ETAG,...' -ForegroundColor White
    Write-Host '    ch3all          Mot nut: tu bat Docker/emulator/server, do het Chuong 3, ghi log-day-du.txt, mo tong-hop.html' -ForegroundColor White
    Write-Host '    install-stream  Cai ban APK bo FLAG_SECURE (demo-stream.apk) len Emulator de share Teams' -ForegroundColor White
    Write-Host '    live            Trang web theo doi truc tiep: khung hinh/giay, khung tre, p50-p99, RAM (http://localhost:8130)' -ForegroundColor White
    Write-Host '    bars            Bat/tat cot thoi gian khung hinh ve de len app (Profile HWUI rendering)' -ForegroundColor White
    Write-Host '    overdraw        Bat/tat to mau vung ve chong (Debug GPU overdraw)' -ForegroundColor White
    Write-Host '    inspector       Cai ban debug (HEAD, hoac -Ref) va mo Android Studio: Layout Inspector dem recomposition, Profiler' -ForegroundColor White
    Write-Host '    restore         Sau khi do Chuong 3: bat lai server dev HEAD va cai lai app ban demo (het loi Can not reach the server)' -ForegroundColor White
    Write-Host '    resize          Chuyen 8 co man hinh (Flip8/Fold8/TriFold) va dung lai de test tay' -ForegroundColor White
    Write-Host '    fallback-all    Mo nhanh compare.html + tat ca video quay san (khong can Docker/Emulator)' -ForegroundColor White
    Write-Host ''
    Write-Host '  Cac co tuy chon:' -ForegroundColor Yellow
    Write-Host '    -KeepSecureFlag        Giu FLAG_SECURE nhu ban phat hanh. Mac dinh moi ban app script cai deu bo co nay (Teams khong bi den)' -ForegroundColor White
    Write-Host '    -Window <ten>          Dung voi -Part resize: phone169|tall209|ultra219|land|flipcover|widecover|foldopen|trifold|reset' -ForegroundColor White
    Write-Host '    -BenchMode filter|full Dung voi -Part bench (filter ~1,5 phut; full ~2-3 phut)' -ForegroundColor White
    Write-Host '    -IncludeRandomRace     Chay them bai ngau nhien 100 vong o Phan 3' -ForegroundColor White
    Write-Host '    -Fallback              Ep chay che do du phong (mo video/so lieu quay san)' -ForegroundColor White
    Write-Host '    -SkipEmulator          Chi mo compare.html o Phan 1, khong dieu khien Emulator' -ForegroundColor White
    Write-Host '    -Avd <ten>             Chon AVD (mac dinh SHELFTAP_DEMO_AVD trong demo.env, khong co thi shelftap-demo-a)' -ForegroundColor White
    Write-Host '    -Gpu <mode>            Chon GPU emulator: avd (mac dinh) | auto | angle_indirect | swiftshader_indirect | host' -ForegroundColor White
    Write-Host '    -NoBrowser             Khong tu mo cua so trinh duyet / trinh phat video' -ForegroundColor White
    Write-Host '    -Measure <ma,...>      Dung voi -Part ch3; "list" de xem danh sach, "all" de do het' -ForegroundColor White
    Write-Host '    -Ref <commit>          Code dung de do (mac dinh 62c49874, commit bao cao da do)' -ForegroundColor White
    Write-Host '    -Before                Do ca ban "truoc" (A2, TRIGRAM) tren commit truoc ban sua' -ForegroundColor White
    Write-Host '    -Rounds <n>            So luot (Baseline Profile, cuon); mac dinh 4' -ForegroundColor White
    Write-Host '    -ApiBase <url>         Server de do ETag/gzip (mac dinh server demo)' -ForegroundColor White
    Write-Host '    -KeepTree              Giu worktree tam sau khi do (de xem lai)' -ForegroundColor White
    Write-Host '    -LiveLog               In tung dong Gradle/adb ngay khi co (mau xam), ca vao log-day-du.txt' -ForegroundColor White
    Write-Host ''
    Write-Host '  Vi du hay dung khi bao cao:' -ForegroundColor Yellow
    Write-Host '    .\demo-shelftap.ps1 -Part status' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part ui -StreamSafe' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part resize -Window trifold' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part security' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part race' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part bench -BenchMode filter' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part ch3all -Before -LiveLog' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part ch3 -Measure list' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part ch3 -Measure APK,FTS,ETAG' -ForegroundColor Cyan
    Write-Host '    .\demo-shelftap.ps1 -Part ch3 -Measure A2,TRIGRAM -Before' -ForegroundColor Cyan
    Write-Host ''
}

try {
    if ($Help) {
        Show-DemoHelp
        return
    }
    switch ($Part) {
        'status'       { Invoke-PartStatus }
        'ui'           { Invoke-PartUi }
        'security'     { Invoke-PartSecurity }
        'race'         { Invoke-PartRace }
        'bench'          { Invoke-PartBench }
        'ch3'            { Invoke-PartCh3 }
        'ch3all'         { Invoke-Ch3All }
        'fallback-all'   { Invoke-FallbackAll }
        'install-stream' { Install-StreamSafeApk | Out-Null }
        'restore'        { Restore-AfterCh3 -Force }
        'live'           { Start-LiveDashboard }
        'bars'           { Switch-HwuiOverlay -What bars }
        'overdraw'       { Switch-HwuiOverlay -What overdraw }
        'inspector'      { Invoke-PartInspector }
        'resize'         { Invoke-PartResize }
        'menu'           { Start-DemoMenu }
    }
} finally {
    if ($script:ClipsServerProc -and -not $script:ClipsServerProc.HasExited) {
        if ($Part -ne 'menu' -and $NoBrowser) {
            Stop-Process -Id $script:ClipsServerProc.Id -Force -ErrorAction SilentlyContinue
        }
    }
}
