$ErrorActionPreference = 'Stop'

function Get-MachiningDatabaseSettings {
    $dbHost = $env:APS_DB_HOST
    $dbPort = $env:APS_DB_PORT
    $dbName = $env:APS_DB_NAME

    if ($env:APS_DB_URL -match '^jdbc:mysql://(?<host>[^:/?]+)(?::(?<port>\d+))?/(?<name>[^?]+)') {
        if (-not $dbHost) { $dbHost = $Matches.host }
        if (-not $dbPort) { $dbPort = $Matches.port }
        if (-not $dbName) { $dbName = $Matches.name }
    }

    if (-not $dbHost) { $dbHost = '127.0.0.1' }
    if (-not $dbPort) { $dbPort = '3306' }
    if (-not $dbName) { $dbName = 'yimu_aps' }
    $dbUser = $env:APS_DB_USERNAME
    if (-not $dbUser) { $dbUser = 'root' }

    return [pscustomobject]@{
        Host = $dbHost
        Port = $dbPort
        Name = $dbName
        User = $dbUser
    }
}

function Get-MachiningMySqlTool {
    param([Parameter(Mandatory = $true)][string]$ToolName)

    if ($env:APS_MYSQL_BIN) {
        $candidate = Join-Path $env:APS_MYSQL_BIN $ToolName
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return (Resolve-Path -LiteralPath $candidate).Path
        }
        if (Test-Path -LiteralPath $env:APS_MYSQL_BIN -PathType Leaf) {
            return (Resolve-Path -LiteralPath $env:APS_MYSQL_BIN).Path
        }
    }

    $command = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }

    $searchRoots = @($env:ProgramFiles, ${env:ProgramFiles(x86)}) | Where-Object { $_ }
    foreach ($root in $searchRoots) {
        $mysqlRoot = Join-Path $root 'MySQL'
        if (-not (Test-Path -LiteralPath $mysqlRoot -PathType Container)) { continue }
        $dirs = Get-ChildItem -LiteralPath $mysqlRoot -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending
        foreach ($dir in $dirs) {
            $candidate = Join-Path $dir.FullName (Join-Path 'bin' $ToolName)
            if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
        }
    }

    throw "$ToolName was not found. Set APS_MYSQL_BIN to the MySQL bin directory."
}

function Get-MachiningConnectionArguments {
    param([Parameter(Mandatory = $true)]$Settings)
    return @(
        "--host=$($Settings.Host)",
        "--port=$($Settings.Port)",
        "--user=$($Settings.User)",
        '--default-character-set=utf8mb4'
    )
}

function Invoke-MachiningMySqlQuery {
    param(
        [Parameter(Mandatory = $true)][string]$MySqlExe,
        [Parameter(Mandatory = $true)]$Settings,
        [string]$Database,
        [Parameter(Mandatory = $true)][string]$Sql
    )

    $arguments = Get-MachiningConnectionArguments -Settings $Settings
    $arguments += @('--batch', '--skip-column-names', "--execute=$Sql")
    if ($Database) { $arguments += "--database=$Database" }

    $output = & $MySqlExe @arguments 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "MySQL query failed: $($output -join "`n")"
    }
    return @($output | ForEach-Object { [string]$_ })
}

function Invoke-MachiningMySqlFile {
    param(
        [Parameter(Mandatory = $true)][string]$MySqlExe,
        [Parameter(Mandatory = $true)]$Settings,
        [Parameter(Mandatory = $true)][string]$Database,
        [Parameter(Mandatory = $true)][string]$BackupFile
    )

    $arguments = Get-MachiningConnectionArguments -Settings $Settings
    $arguments += @('--batch', '--database=' + $Database)
    $argumentLine = ($arguments | ForEach-Object {
        if ($_ -match '\s') { '"' + $_ + '"' } else { $_ }
    }) -join ' '

    $startInfo = New-Object System.Diagnostics.ProcessStartInfo
    $startInfo.FileName = $MySqlExe
    $startInfo.Arguments = $argumentLine
    $startInfo.UseShellExecute = $false
    $startInfo.CreateNoWindow = $true
    $startInfo.RedirectStandardInput = $true
    $startInfo.RedirectStandardOutput = $true
    $startInfo.RedirectStandardError = $true

    $process = New-Object System.Diagnostics.Process
    $process.StartInfo = $startInfo
    if (-not $process.Start()) { throw 'Could not start MySQL client.' }

    $stdoutTask = $process.StandardOutput.ReadToEndAsync()
    $stderrTask = $process.StandardError.ReadToEndAsync()
    $inputStream = $null
    $exitCode = $null
    try {
        $inputStream = [System.IO.File]::OpenRead($BackupFile)
        $copyTask = $inputStream.CopyToAsync($process.StandardInput.BaseStream)
        [void]$copyTask.GetAwaiter().GetResult()
        $process.StandardInput.Close()
        $process.WaitForExit()
        $exitCode = $process.ExitCode
        $stdout = $stdoutTask.GetAwaiter().GetResult()
        $stderr = $stderrTask.GetAwaiter().GetResult()
    } catch {
        if (-not $process.HasExited) { $process.Kill() }
        throw
    } finally {
        if ($inputStream) { $inputStream.Dispose() }
        $process.Dispose()
    }

    if ($exitCode -ne 0) {
        throw "MySQL restore failed (exit $exitCode): $stdout $stderr"
    }
}

function Get-MachiningRowCountSql {
    return @"
SELECT 'sales_order', COUNT(*) FROM sales_order
UNION ALL SELECT 'order_operation', COUNT(*) FROM order_operation
UNION ALL SELECT 'work_report', COUNT(*) FROM work_report
UNION ALL SELECT 'schedule_run', COUNT(*) FROM schedule_run
UNION ALL SELECT 'schedule_task', COUNT(*) FROM schedule_task
UNION ALL SELECT 'app_user', COUNT(*) FROM app_user
UNION ALL SELECT 'audit_log', COUNT(*) FROM audit_log;
"@
}

function Set-MachiningMySqlPassword {
    param([switch]$AllowEmptyPassword)

    if (-not $env:APS_DB_PASSWORD -and -not $AllowEmptyPassword) {
        $secure = Read-Host 'MySQL password (input hidden)' -AsSecureString
        $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
        try {
            $env:APS_DB_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
        } finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
        }
    }
    $env:MYSQL_PWD = $env:APS_DB_PASSWORD
}
