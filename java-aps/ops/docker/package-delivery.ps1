[CmdletBinding()]
param(
    [string]$Version = '0.1.0',
    [switch]$SkipImageArchive
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$releaseDir = Join-Path $projectRoot "dist\release-$Version"
$runtimeZip = Join-Path $releaseDir "yimu-aps-runtime-$Version.zip"
$sourceZip = Join-Path $releaseDir "yimu-aps-source-$Version.zip"
$imageTar = Join-Path $releaseDir "yimu-aps-images-$Version.tar"
$checksumFile = Join-Path $releaseDir 'SHA256SUMS.txt'

New-Item -ItemType Directory -Path $releaseDir -Force | Out-Null
$expectedOutputs = @($runtimeZip, $sourceZip, $checksumFile)
if (-not $SkipImageArchive) { $expectedOutputs += $imageTar }
foreach ($file in $expectedOutputs) {
    if (Test-Path -LiteralPath $file) {
        throw "Release artifact already exists: $file. Use a new immutable version or move the previous release aside."
    }
}

function Invoke-DockerCommand {
    param([string[]]$Arguments)
    & docker @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "docker $($Arguments -join ' ') failed with exit code $LASTEXITCODE"
    }
}

function New-ZipFromDirectory {
    param(
        [string]$SourceDirectory,
        [string]$DestinationPath
    )

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $sourcePrefix = $SourceDirectory.TrimEnd(
        [System.IO.Path]::DirectorySeparatorChar,
        [System.IO.Path]::AltDirectorySeparatorChar
    )
    $archive = [System.IO.Compression.ZipFile]::Open(
        $DestinationPath,
        [System.IO.Compression.ZipArchiveMode]::Create
    )
    try {
        Get-ChildItem -LiteralPath $sourcePrefix -Recurse -Force -File | ForEach-Object {
            $relativePath = $_.FullName.Substring($sourcePrefix.Length).TrimStart(
                [System.IO.Path]::DirectorySeparatorChar,
                [System.IO.Path]::AltDirectorySeparatorChar
            ) -replace '\\', '/'
            [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
                $archive,
                $_.FullName,
                $relativePath,
                [System.IO.Compression.CompressionLevel]::Optimal
            )
        }
    } finally {
        $archive.Dispose()
    }
}

if (-not $SkipImageArchive) {
    Invoke-DockerCommand -Arguments @('image', 'inspect', "yimu-aps:$Version") | Out-Null
    Invoke-DockerCommand -Arguments @('image', 'inspect', 'mysql:8.0') | Out-Null
    Write-Host "Saving offline image archive ..."
    Invoke-DockerCommand -Arguments @(
        'save', '--output', $imageTar, "yimu-aps:$Version", 'mysql:8.0'
    )
}

$tempRoot = Join-Path $env:TEMP ("yimu-delivery-" + [Guid]::NewGuid().ToString('N'))
$runtimeStage = Join-Path $tempRoot 'runtime'
$sourceStage = Join-Path $tempRoot 'source'
New-Item -ItemType Directory -Path $runtimeStage -Force | Out-Null
New-Item -ItemType Directory -Path $sourceStage -Force | Out-Null

try {
    $rootFiles = @(
        'compose.yaml', 'compose.dev.yaml', '.env.example', 'README.md', '.gitattributes'
    )
    foreach ($name in $rootFiles) {
        Copy-Item -LiteralPath (Join-Path $projectRoot $name) -Destination $runtimeStage
    }

    Copy-Item -LiteralPath (Join-Path $projectRoot 'docs') -Destination (Join-Path $runtimeStage 'docs') -Recurse
    Copy-Item -LiteralPath (Join-Path $projectRoot 'docker') -Destination (Join-Path $runtimeStage 'docker') -Recurse

    New-Item -ItemType Directory -Path (Join-Path $runtimeStage 'ops\docker') -Force | Out-Null
    $runtimeDockerCommands = @(
        'backup.cmd', 'down.cmd', 'logs.cmd', 'restore-test.cmd',
        'status.cmd', 'up-dev.cmd', 'up.cmd'
    )
    foreach ($name in $runtimeDockerCommands) {
        Copy-Item -LiteralPath (Join-Path $projectRoot "ops\docker\$name") `
            -Destination (Join-Path $runtimeStage "ops\docker\$name")
    }
    Copy-Item -LiteralPath (Join-Path $projectRoot 'ops\windows') -Destination (Join-Path $runtimeStage 'ops\windows') -Recurse

    New-Item -ItemType Directory -Path (Join-Path $runtimeStage 'config') -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $projectRoot 'config\local-env.example.cmd') `
        -Destination (Join-Path $runtimeStage 'config\local-env.example.cmd')

    $forbidden = Get-ChildItem -LiteralPath $runtimeStage -Recurse -Force -File | Where-Object {
        $_.Name -in @('.env', 'local-env.cmd', 'local-env.ps1') -or
        $_.FullName -match '\\ops\\local\\' -or
        $_.FullName -match '\\docs\\learning\\' -or
        $_.Extension -in @('.log', '.tar')
    }
    if ($forbidden) {
        throw "Refusing to package local secrets or temporary files: $($forbidden.FullName -join '; ')"
    }

    New-ZipFromDirectory -SourceDirectory $runtimeStage -DestinationPath $runtimeZip

    Get-ChildItem -LiteralPath $runtimeStage -Force | ForEach-Object {
        Copy-Item -LiteralPath $_.FullName -Destination $sourceStage -Recurse -Force
    }
    $sourceDockerDir = Join-Path $sourceStage 'ops\docker'
    Get-ChildItem -LiteralPath (Join-Path $projectRoot 'ops\docker') -File | ForEach-Object {
        Copy-Item -LiteralPath $_.FullName -Destination $sourceDockerDir -Force
    }
    foreach ($name in @('pom.xml', 'Dockerfile', '.dockerignore', '.gitignore')) {
        Copy-Item -LiteralPath (Join-Path $projectRoot $name) -Destination $sourceStage
    }
    Copy-Item -LiteralPath (Join-Path $projectRoot 'src') -Destination (Join-Path $sourceStage 'src') -Recurse

    New-ZipFromDirectory -SourceDirectory $sourceStage -DestinationPath $sourceZip

    $hashFiles = @($runtimeZip, $sourceZip)
    if (-not $SkipImageArchive) { $hashFiles += $imageTar }
    $checksumLines = foreach ($file in $hashFiles) {
        $hash = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant()
        "$hash  $([System.IO.Path]::GetFileName($file))"
    }
    $checksumText = ($checksumLines -join "`n") + "`n"
    [System.IO.File]::WriteAllText(
        $checksumFile,
        $checksumText,
        [System.Text.ASCIIEncoding]::new()
    )

    Write-Host "Delivery package created: $releaseDir"
    Get-ChildItem -LiteralPath $releaseDir -File | ForEach-Object {
        $sizeMb = [math]::Round($_.Length / 1MB, 2)
        Write-Host ("  {0,-48} {1,10} MB" -f $_.Name, $sizeMb)
    }
    Write-Host "SHA256SUMS.txt covers the runtime ZIP, source ZIP and, when present, image TAR."
} finally {
    if (Test-Path -LiteralPath $tempRoot) {
        Remove-Item -LiteralPath $tempRoot -Recurse -Force
    }
}
