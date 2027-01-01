# Creates (or repairs) the local role and database "shelftap" with the password from server/.env.
# psql asks for the password of the PostgreSQL admin account. Existing data is kept.
param([int]$Port = 5432, [string]$Superuser = 'postgres', [string]$Psql = '')
$ErrorActionPreference = 'Stop'
$envFile = Join-Path $PSScriptRoot '..\.env'
if (-not (Test-Path $envFile)) { throw 'server\.env is missing: copy server\.env.example and fill it in (server\README.md).' }
$line = Get-Content $envFile | Where-Object { $_ -match '^\s*SHELFTAP_DB_PASSWORD=' } | Select-Object -First 1
$password = ($line -replace '^\s*SHELFTAP_DB_PASSWORD=', '').Trim().Trim('"').Trim("'")
if (-not $password) { throw 'SHELFTAP_DB_PASSWORD is empty in server\.env' }

if (-not $Psql) {
    $onPath = Get-Command psql -ErrorAction SilentlyContinue
    $service = Get-CimInstance Win32_Service -Filter "Name LIKE 'postgresql%18'" | Select-Object -First 1
    if ($service -and $service.PathName -match '^"?(.*?)\\pg_ctl\.exe') { $Psql = Join-Path $matches[1] 'psql.exe' }
    elseif ($onPath) { $Psql = $onPath.Source }
    else { throw 'psql not found: pass -Psql "C:\...\bin\psql.exe"' }
}

$quoted = $password.Replace("'", "''")
$sql = @"
SELECT 'CREATE ROLE shelftap LOGIN' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'shelftap')\gexec
ALTER ROLE shelftap LOGIN PASSWORD '$quoted';
SELECT 'CREATE DATABASE shelftap OWNER shelftap ENCODING ''UTF8'' TEMPLATE template0'
 WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'shelftap')\gexec
"@
$file = New-TemporaryFile
try {
    Set-Content -Path $file -Value $sql -Encoding Ascii
    & $Psql -h localhost -p $Port -U $Superuser -d postgres -q -v ON_ERROR_STOP=1 -f $file.FullName
    if ($LASTEXITCODE -ne 0) { throw "psql failed ($LASTEXITCODE)" }
} finally {
    Remove-Item $file -Force
}
Write-Host "OK: database 'shelftap' on localhost:$Port is ready. Next: server\scripts\run-server.ps1"
