[CmdletBinding()]
param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$BackupFile,
    [string]$TargetDatabase,
    [switch]$AllowEmptyPassword
)

. (Join-Path $PSScriptRoot 'DbCommon.ps1')

$resolvedBackup = Resolve-Path -LiteralPath $BackupFile -ErrorAction Stop
if (-not (Test-Path -LiteralPath $resolvedBackup.Path -PathType Leaf)) {
    throw "Backup file was not found: $BackupFile"
}
$BackupFile = $resolvedBackup.Path

if (-not $TargetDatabase) {
    $TargetDatabase = 'yimu_aps_restore_' + (Get-Date -Format 'yyyyMMdd_HHmmss')
}
if ($TargetDatabase -notmatch '^yimu_aps_restore_[A-Za-z0-9_]+$' -or $TargetDatabase.Length -gt 64) {
    throw 'TargetDatabase must start with yimu_aps_restore_ and contain only letters, digits and underscores.'
}

$settings = Get-MachiningDatabaseSettings
if ($TargetDatabase -eq $settings.Name -or $TargetDatabase -in @('yimu_aps', 'yimu_aps_test')) {
    throw 'Refusing to restore into an existing application database.'
}

$mysqlExe = Get-MachiningMySqlTool -ToolName 'mysql.exe'
Set-MachiningMySqlPassword -AllowEmptyPassword:$AllowEmptyPassword

Write-Host 'Safety check: scanning dump for database-switching statements ...'
$reader = [System.IO.StreamReader]::new($BackupFile, [System.Text.Encoding]::UTF8, $true)
try {
    $lineNumber = 0
    while ($null -ne ($line = $reader.ReadLine())) {
        $lineNumber++
        if ($line -match '^\s*(USE|CREATE\s+DATABASE|DROP\s+DATABASE|ALTER\s+DATABASE)\b') {
            throw "Refusing restore: line $lineNumber contains a database selection/statement. Use a backup created by Backup-Database.ps1."
        }
    }
} finally {
    $reader.Dispose()
}

$existing = Invoke-MachiningMySqlQuery -MySqlExe $mysqlExe -Settings $settings `
    -Sql "SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = '$TargetDatabase';"
if ($existing) {
    throw "Target database already exists: $TargetDatabase. Choose a new name; nothing was overwritten."
}

Write-Host "Creating empty test schema '$TargetDatabase' ..."
Invoke-MachiningMySqlQuery -MySqlExe $mysqlExe -Settings $settings `
    -Sql "CREATE DATABASE ``$TargetDatabase`` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

Write-Host 'Restoring backup. This does not modify the source application schema ...'
try {
    Invoke-MachiningMySqlFile -MySqlExe $mysqlExe -Settings $settings `
        -Database $TargetDatabase -BackupFile $BackupFile
} catch {
    Write-Host "Restore failed. The partial schema '$TargetDatabase' was kept for inspection and was not dropped."
    throw
}

$targetRows = Invoke-MachiningMySqlQuery -MySqlExe $mysqlExe -Settings $settings `
    -Database $TargetDatabase -Sql (Get-MachiningRowCountSql)
$actualCounts = [ordered]@{}
foreach ($line in $targetRows) {
    $parts = $line -split "`t", 2
    if ($parts.Count -eq 2) { $actualCounts[$parts[0]] = [long]$parts[1] }
}

$expectedCounts = [ordered]@{}
$countsPath = "$BackupFile.counts.txt"
if (Test-Path -LiteralPath $countsPath -PathType Leaf) {
    foreach ($line in Get-Content -LiteralPath $countsPath) {
        $parts = $line -split "`t", 2
        if ($parts.Count -eq 2) { $expectedCounts[$parts[0]] = [long]$parts[1] }
    }
    $comparisonSource = 'backup counts manifest'
} else {
    Write-Warning "Counts file not found. Comparing with the current source schema instead; later source changes can make this differ."
    $sourceRows = Invoke-MachiningMySqlQuery -MySqlExe $mysqlExe -Settings $settings `
        -Database $settings.Name -Sql (Get-MachiningRowCountSql)
    foreach ($line in $sourceRows) {
        $parts = $line -split "`t", 2
        if ($parts.Count -eq 2) { $expectedCounts[$parts[0]] = [long]$parts[1] }
    }
    $comparisonSource = 'current source database'
}

$mismatches = @()
$requiredTables = @(
    'sales_order', 'order_operation', 'work_report', 'schedule_run',
    'schedule_task', 'app_user', 'audit_log'
)
foreach ($table in $requiredTables) {
    if (-not $expectedCounts.Contains($table)) {
        $mismatches += "Missing expected count for $table"
    }
    if (-not $actualCounts.Contains($table)) {
        $mismatches += "$table is missing from restored database"
    }
}

Write-Host "Key table verification ($comparisonSource):"
foreach ($table in $expectedCounts.Keys) {
    $expected = $expectedCounts[$table]
    $actual = $actualCounts[$table]
    if ($null -eq $actual) {
        $mismatches += "$table is missing from restored database"
        Write-Host "  $table : MISSING"
    } else {
        $status = if ($expected -eq $actual) { 'OK' } else { 'MISMATCH' }
        Write-Host ("  {0,-20} expected={1,10} restored={2,10} {3}" -f $table, $expected, $actual, $status)
        if ($expected -ne $actual) {
            $mismatches += "$table expected $expected but restored $actual"
        }
    }
}
if ($actualCounts.Count -eq 0) {
    $mismatches += 'No key table counts were returned by the restored schema.'
}
if ($mismatches.Count -gt 0) {
    throw "Restore count verification failed: $($mismatches -join '; ')"
}

Write-Host "Restore verified in isolated schema: $TargetDatabase"
Write-Host "No application was switched to this schema. To inspect it, use MySQL or start a separate app instance with APS_DB_NAME/APS_DB_URL pointing to it."
