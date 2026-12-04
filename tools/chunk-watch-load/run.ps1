param(
    [Parameter(Mandatory = $true)][string]$BeforeServer,
    [Parameter(Mandatory = $true)][string]$AfterServer,
    [string]$OutputDirectory = 'build/chunk-watch-load',
    [long]$CpuAffinityMask = 0xffff
)

$ErrorActionPreference = 'Stop'
$watcherOutput = [IO.Path]::GetFullPath($OutputDirectory)
$watcherClasses = Join-Path $watcherOutput 'classes'
$watcherBefore = (Resolve-Path -LiteralPath $BeforeServer).Path
$watcherAfter = (Resolve-Path -LiteralPath $AfterServer).Path
New-Item -ItemType Directory -Path $watcherClasses -Force | Out-Null
& javac -proc:none -encoding UTF-8 -cp $watcherBefore -d $watcherClasses (Join-Path $PSScriptRoot 'WatcherLoad.java')
if ($LASTEXITCODE -ne 0) { throw 'Watcher probe compilation failed' }

# NMS is sealed, so each probe must share the copied server JAR's code source.
Add-Type -AssemblyName System.IO.Compression.FileSystem
foreach ($watcherArtifact in @(@{Name = 'before'; Source = $watcherBefore}, @{Name = 'after'; Source = $watcherAfter})) {
    $watcherJar = Join-Path $watcherOutput "$($watcherArtifact.Name)-probe.jar"
    if ($watcherJar -eq $watcherBefore -or $watcherJar -eq $watcherAfter) {
        throw 'Probe output must differ from the input server JARs'
    }
    Copy-Item -LiteralPath $watcherArtifact.Source -Destination $watcherJar
    $watcherArchive = [IO.Compression.ZipFile]::Open($watcherJar, [IO.Compression.ZipArchiveMode]::Update)
    try {
        $watcherClass = 'net/minecraft/server/v1_8_R3/WatcherLoad.class'
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($watcherArchive, (Join-Path $watcherClasses $watcherClass), $watcherClass) | Out-Null
    } finally {
        $watcherArchive.Dispose()
    }
}

foreach ($watcherCase in @(@{Label = 'before1'; Core = 'before'}, @{Label = 'after1'; Core = 'after'}, @{Label = 'after2'; Core = 'after'}, @{Label = 'before2'; Core = 'before'})) {
    $watcherJar = Join-Path $watcherOutput "$($watcherCase.Core)-probe.jar"
    $watcherLog = Join-Path $watcherOutput "$($watcherCase.Label).log"
    $watcherError = Join-Path $watcherOutput "$($watcherCase.Label).err"
    $watcherProcess = Start-Process -FilePath (Get-Command java.exe).Source -ArgumentList @(
        '-Xms3G', '-Xmx3G', '-XX:+UseZGC', '-XX:+ZGenerational', '-XX:ActiveProcessorCount=10',
        '-cp', ('"' + $watcherJar + '"'), 'net.minecraft.server.v1_8_R3.WatcherLoad'
    ) -WorkingDirectory $watcherOutput -WindowStyle Hidden -PassThru -RedirectStandardOutput $watcherLog -RedirectStandardError $watcherError
    $watcherProcess.ProcessorAffinity = $CpuAffinityMask
    $watcherProcess.WaitForExit()
    $watcherProcess.Refresh()
    if ($watcherProcess.ExitCode -ne 0) {
        Get-Content -LiteralPath $watcherError
        throw "Watcher probe $($watcherCase.Label) failed"
    }
    Get-Content -LiteralPath $watcherLog | Select-String '^RESULT'
    $watcherProcess.Dispose()
}
