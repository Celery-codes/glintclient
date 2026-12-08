# Keeps the Rust build cache from eating the disk. Cargo never deletes old artifacts,
# and every version bump leaves a full stale set behind, so launcher/target grew to
# 56 GB over forty releases. build-release.ps1 runs this after every release; it can
# also be run by hand:
#
#   .\scripts\clean-build-cache.ps1          # trim what is over the caps
#   .\scripts\clean-build-cache.ps1 -All     # delete every build cache
#
# Everything removed here is rebuilt by the next build (a few minutes slower once).
# It covers this worktree and its sibling (glintclient / glintclient-personal).
param(
    # A debug or release cache larger than this is deleted whole.
    [double]$CapGB = 10,
    [switch]$All
)
$ErrorActionPreference = "Continue"

function Get-SizeGB([string]$path) {
    if (-not (Test-Path -LiteralPath $path)) { return 0 }
    $sum = (Get-ChildItem -LiteralPath $path -Recurse -Force -File -ErrorAction SilentlyContinue |
        Measure-Object Length -Sum).Sum
    return [double]$sum / 1GB
}

function Remove-Dir([string]$path, [string]$why) {
    if (-not (Test-Path -LiteralPath $path)) { return }
    $size = Get-SizeGB $path
    Remove-Item -LiteralPath $path -Recurse -Force -Confirm:$false -ErrorAction SilentlyContinue
    Write-Host ("Removed {0} ({1:N1} GB, {2})" -f $path, $size, $why)
}

$launcher = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$repo = Split-Path $launcher -Parent
$parent = Split-Path $repo -Parent
$targets = @(@("glintclient", "glintclient-personal") |
    ForEach-Object { Join-Path $parent "$_\launcher\target" }) + @(Join-Path $launcher "target") |
    Select-Object -Unique | Where-Object { Test-Path -LiteralPath $_ }

foreach ($target in $targets) {
    # Incremental data is the fastest-growing part and only speeds up the next rebuild
    # of Glint's own two crates.
    Remove-Dir (Join-Path $target "debug\incremental") "incremental data"

    $debug = Join-Path $target "debug"
    if ($All -or (Get-SizeGB $debug) -gt $CapGB) { Remove-Dir $debug "debug cache over $CapGB GB" }

    # The release cache keeps the next release build short, so it stays until it is
    # over the cap. The finished installers in bundle\ are always kept.
    $release = Join-Path $target "release"
    if ($All -or (Get-SizeGB $release) -gt $CapGB) {
        foreach ($name in "deps", "build", ".fingerprint", "incremental", "examples") {
            Remove-Dir (Join-Path $release $name) "release cache over $CapGB GB"
        }
    }

    # Installers from earlier versions.
    $nsis = Join-Path $target "release\bundle\nsis"
    if (Test-Path -LiteralPath $nsis) {
        Get-ChildItem -LiteralPath $nsis -Filter "Glint_*_x64-setup.exe*" |
            Sort-Object LastWriteTime -Descending | Select-Object -Skip 2 |
            Remove-Item -Force -Confirm:$false -ErrorAction SilentlyContinue
    }
}

# The in-app updater leaves one folder per update in %TEMP% and never removes it.
Get-ChildItem -LiteralPath $env:TEMP -Directory -Filter "Glint-*-updater-*" -ErrorAction SilentlyContinue |
    Where-Object { $_.LastWriteTime -lt (Get-Date).AddDays(-1) } |
    ForEach-Object { Remove-Item -LiteralPath $_.FullName -Recurse -Force -Confirm:$false -ErrorAction SilentlyContinue }
