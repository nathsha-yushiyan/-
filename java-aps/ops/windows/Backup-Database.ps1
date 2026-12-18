[CmdletBinding()]
param(
    [string]$OutputDirectory,
    [switch]$AllowEmptyPassword
)

. (Join-Path $PSScriptRoot 'DbCommon.ps1')

$projectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if (-not $OutputDirectory) {
    $OutputDirectory = Join-Path $projectRoot 'backups'
}
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
$OutputDirectory = (Resolve-Path -LiteralPath $OutputDirectory).Path

$settings = Get-MachiningDatabaseSettings
$mysqlExe = Get-MachiningMySqlTool -ToolName 'mysql.exe'
$dumpExe = Get-MachiningMySqlTool -ToolName 'mysqldump.exe'
Set-MachiningMySqlPassword -AllowEmptyPassword:$AllowEmptyPassword

if (-not $settings.Name -or $settings.Name -notmatch '^[A-Za-z0-9_]+$') {
    throw "Unsafe database name: '$($settings.Name)'"
}

$timestamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$backupPath = Join-Path $OutputDirectory "$($settings.Name)-$timestamp.sql"
if (Test-Path -LiteralPath $backupPath) {
    throw "Backup already exists: $backupPath"
}

$arguments = Get-MachiningConnectionArguments -Settings $settings
$arguments += @(
    '--single-transaction',
    '--quick',
    '--routines',
    '--triggers',
    '--hex-blob',
    '--no-tablespaces',
    '--set-gtid-purged=OFF',
    "--result-file=$backupPath",
    $settings.Name
)

Write-Host "Backing up database '$($settings.Name)' at $($settings.Host):$($settings.Port) ..."
$dumpOutput = & $dumpExe @arguments 2>&1
if ($LASTEXITCODE -ne 0) {
    if (Test-Path -LiteralPath $backupPath) {
        Remove-Item -LiteralPath $backupPath -Force
    }
    throw "mysqldump failed: $($dumpOutput -join "`n")"
}
if (-not (Test-Path -LiteralPath $backupPath -PathType Leaf)) {
    throw 'mysqldump did not create the backup file.'
}
$fileInfo = Get-Item -LiteralPath $backupPath
if ($fileInfo.Length -eq 0) {
    Remove-Item -LiteralPath $backupPath -Force
    throw 'mysqldump created an empty backup file.'
}

$countOutput = Invoke-MachiningMySqlQuery -MySqlExe $mysqlExe -Settings $settings `
    -Database $settings.Name -Sql (Get-MachiningRowCountSql)
$counts = [ordered]@{}
foreach ($line in $countOutput) {
    $parts = $line -split "`t", 2
    if ($parts.Count -eq 2) { $counts[$parts[0]] = [long]$parts[1] }
}

$countLines = foreach ($key in $counts.Keys) { "$key`t$($counts[$key])" }
$countsPath = "$backupPath.counts.txt"
Set-Content -LiteralPath $countsPath -Value $countLines -Encoding UTF8

$manifest = [ordered]@{
    database = $settings.Name
    createdAt = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
    backupFile = $fileInfo.Name
    bytes = $fileInfo.Length
    rowCounts = $counts
}
$manifestPath = "$backupPath.manifest.json"
$manifest | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $manifestPath -Encoding UTF8

Write-Host "Backup completed: $backupPath"
Write-Host "Row counts: $countsPath"
foreach ($key in $counts.Keys) {
    Write-Host ("  {0,-20} {1,10}" -f $key, $counts[$key])
}
Write-Host 'Store the SQL file and its counts/manifest files together in a safe location.'
