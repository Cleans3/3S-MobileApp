# Starts the desktop app against the local server. -Mode kiosk (default), desk (librarian login) or gate (book gate).
param([ValidateSet('kiosk', 'desk', 'gate')][string]$Mode = 'kiosk')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
# Only the gate key: the other secrets in server/.env belong to the server.
$line = Get-Content (Join-Path $root 'server\.env') | Where-Object { $_ -match '^\s*SHELFTAP_GATE_KEY=' } | Select-Object -First 1
$env:SHELFTAP_GATE_KEY = ($line -replace '^\s*SHELFTAP_GATE_KEY=', '').Trim().Trim('"').Trim("'")
$env:SHELFTAP_API = 'http'
$env:SHELFTAP_MODE = $Mode
& (Join-Path $root 'gradlew.bat') -p $root ':desktop:run'
