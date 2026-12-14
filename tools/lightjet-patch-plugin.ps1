# Puts a freshly compiled bundled plugin into the installed LightJet on Windows without a full installer build.
# Usage: ./tools/lightjet-patch-plugin.ps1 -Plugin lightjet-t3code [-Target //plugins/lightjet-t3code:lightjet-t3code] [-InstallDir <dir>]
# Needs one earlier full build (out/idea-ce/dist.all) for the plugin.xml with the patched version and the searchable options.
param(
  [Parameter(Mandatory = $true)][string]$Plugin,
  [string]$Target = "//plugins/${Plugin}:${Plugin}",
  [string]$InstallDir = (Join-Path $env:LOCALAPPDATA 'Programs\LightJet')
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem

$repo = Split-Path -Parent $PSScriptRoot
$jarName = "$Plugin.jar"
$distJar = Join-Path $repo "out\idea-ce\dist.all\plugins\$Plugin\lib\$jarName"
$installedJar = Join-Path $InstallDir "plugins\$Plugin\lib\$jarName"
foreach ($path in $distJar, $installedJar) {
  if (-not (Test-Path $path)) { throw "Not found: $path (this script handles plugins with one jar named after the plugin folder)" }
}
$running = Get-Process idea64 -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.StartsWith($InstallDir, 'OrdinalIgnoreCase') }
if ($running) { throw "Quit LightJet first (idea64.exe pid $($running.Id -join ', '))." }

& (Join-Path $repo 'bazel.cmd') build $Target
if ($LASTEXITCODE -ne 0) { throw "Bazel build failed: $Target" }
$label = $Target -replace '^//', ''
$package, $name = $label -split ':', 2
$bazelJar = Join-Path $repo "out\bazel-bin\$($package -replace '/', '\')\$name.jar"
if (-not (Test-Path $bazelJar)) { throw "Bazel output not found: $bazelJar" }

# Keep the build's plugin.xml (it carries the version) and searchable options; take everything else from Bazel.
# __index__ is dropped: it indexes the old entries, and the class loader reads a jar without it.
$newJar = Join-Path ([IO.Path]::GetTempPath()) "lightjet-$Plugin-$PID.jar"
$keep = { param($entryName) $entryName -eq 'META-INF/plugin.xml' -or $entryName -like '*searchableOptions.json' }
Remove-Item $newJar -ErrorAction SilentlyContinue
$out = [IO.Compression.ZipFile]::Open($newJar, 'Create')
try {
  foreach ($source in @(@{ Path = $distJar; Take = { param($n) & $keep $n } },
                        @{ Path = $bazelJar; Take = { param($n) -not (& $keep $n) } })) {
    $zip = [IO.Compression.ZipFile]::OpenRead($source.Path)
    try {
      foreach ($entry in $zip.Entries) {
        if ($entry.FullName.EndsWith('/') -or -not (& $source.Take $entry.FullName)) { continue }
        $newEntry = $out.CreateEntry($entry.FullName)
        $reader = $entry.Open(); $writer = $newEntry.Open()
        try { $reader.CopyTo($writer) } finally { $writer.Dispose(); $reader.Dispose() }
      }
    }
    finally { $zip.Dispose() }
  }
}
finally { $out.Dispose() }

$backup = "$installedJar.bak"
Copy-Item $installedJar $backup -Force
Copy-Item $newJar $installedJar -Force
Remove-Item $newJar
Write-Output "Installed $Target into $installedJar (previous jar: $backup)"
