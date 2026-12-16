# Builds the signed Windows installer, with the keys from launcher/.env.release compiled
# in so the people you give it to never have to enter anything, and writes the
# `latest.json` the in-app updater reads. With -Publish it also creates the GitHub
# release and uploads both, which is what makes installed copies offer the update.
#
#   cd launcher
#   .\scripts\build-release.ps1            # build only
#   .\scripts\build-release.ps1 -Publish   # build, then publish to GitHub Releases
#
# .env.release is git-ignored (see .env.example for its shape). The GLINT_* values are
# read by glint-core at compile time with option_env!, so nothing is written into the
# source. TAURI_SIGNING_PRIVATE_KEY signs the installer so installed copies accept it.
param(
    [switch]$Publish,
    # Release notes shown in the update prompt. Defaults to a one-liner.
    [string]$Notes = ""
)
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

$envFile = ".env.release"
if (Test-Path $envFile) {
    foreach ($line in Get-Content $envFile) {
        if ($line -match '^\s*(#|$)' -or $line -notmatch '=') { continue }
        $name, $value = $line -split '=', 2
        Set-Item -Path "env:$($name.Trim())" -Value $value.Trim().Trim('"')
    }
} else {
    Write-Warning "$envFile not found; building with whatever is already in the environment."
}

if (-not $env:GLINT_CURSEFORGE_API_KEY) {
    Write-Warning "GLINT_CURSEFORGE_API_KEY is not set: this build will search Modrinth only."
}
if (-not $env:GLINT_AZURE_CLIENT_ID) {
    Write-Warning "GLINT_AZURE_CLIENT_ID is not set: users will have to paste a client ID before signing in."
}
if (-not $env:GLINT_DISCORD_CLIENT_ID) {
    Write-Warning "GLINT_DISCORD_CLIENT_ID is not set: this build will show no Discord presence."
}
if (-not $env:GLINT_SUPABASE_URL -or -not $env:GLINT_SUPABASE_ANON_KEY) {
    Write-Warning "GLINT_SUPABASE_URL / GLINT_SUPABASE_ANON_KEY are not set: this build will have no Friends page."
}
if (-not $env:TAURI_SIGNING_PRIVATE_KEY) {
    throw "TAURI_SIGNING_PRIVATE_KEY is not set. Without it installed copies refuse the update. See .env.example."
}
if ($null -eq $env:TAURI_SIGNING_PRIVATE_KEY_PASSWORD) {
    # The key was generated without a password; the CLI still wants the variable.
    $env:TAURI_SIGNING_PRIVATE_KEY_PASSWORD = ""
}

$config = Get-Content "src-tauri\tauri.conf.json" -Raw | ConvertFrom-Json
$version = $config.version
$repo = "Celery-codes/glintclient"
$tag = "v$version"

if ($Publish) {
    gh release view $tag --repo $repo 2>$null | Out-Null
    if ($LASTEXITCODE -eq 0) {
        throw "Release $tag already exists. Bump `"version`" in src-tauri/tauri.conf.json and package.json first."
    }
}

npm run tauri build
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

# The Glint mod, at the same version. Every instance downloads the newest jar from
# the latest release on launch, so a release without one would leave players on the
# previous mod.
$modDir = Join-Path $PSScriptRoot "..\..\client-mod"
Push-Location $modDir
try {
    (Get-Content gradle.properties) -replace '^version=.*', "version=$version" | Set-Content gradle.properties
    .\gradlew build --console=plain -q
    if ($LASTEXITCODE -ne 0) { throw "The mod build failed." }
} finally {
    Pop-Location
}
$modJar = Get-Item (Join-Path $modDir "build\libs\glintclient-$version.jar")

# Builds for Minecraft versions the mod has moved on from, attached as they were
# released. The launcher only looks at the latest release and gives each instance the
# build made for its version, so without these new instances on them would have no mod.
$olderMods = @(
    @{ Tag = "v0.75.0"; Name = "glintclient-0.75.0.jar" }  # Minecraft 26.3
)
$olderDir = Join-Path (Resolve-Path "target") "older-mods"
New-Item -ItemType Directory -Force $olderDir | Out-Null
$olderJars = @(foreach ($old in $olderMods) {
    gh release download $old.Tag --repo $repo --pattern $old.Name --dir $olderDir --clobber
    if ($LASTEXITCODE -ne 0) { throw "Couldn't download $($old.Name) from $($old.Tag)." }
    Join-Path $olderDir $old.Name
})

# The workspace's target dir (launcher/target), not src-tauri/target.
$bundle = "target\release\bundle\nsis"
$installer = Get-ChildItem "$bundle\Glint_${version}_x64-setup.exe"
$signature = Get-Content "$($installer.FullName).sig" -Raw

if (-not $Notes) { $Notes = "Glint $version" }
$latest = [ordered]@{
    version  = $version
    notes    = $Notes
    pub_date = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
    platforms = [ordered]@{
        "windows-x86_64" = [ordered]@{
            signature = $signature.Trim()
            url       = "https://github.com/$repo/releases/download/$tag/$($installer.Name)"
        }
    }
}
$latestPath = Join-Path $bundle "latest.json"
[IO.File]::WriteAllText($latestPath, ($latest | ConvertTo-Json -Depth 5), (New-Object Text.UTF8Encoding $false))

Write-Host ""
Write-Host "Installer: $($installer.FullName)"
Write-Host "Updater feed: $latestPath"
Write-Host "Mod: $($modJar.FullName)"
Write-Host "Older mod builds: $($olderJars -join ', ')"

if ($Publish) {
    gh release create $tag $installer.FullName $latestPath $modJar.FullName @olderJars --repo $repo --title "Glint $version" --notes $Notes
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    Write-Host "Published https://github.com/$repo/releases/tag/$tag"
    Write-Host "Installed copies will offer this version the next time they open."
}

# Trim the build caches so they cannot grow without limit. Never fails the release.
try { & (Join-Path $PSScriptRoot "clean-build-cache.ps1") } catch { Write-Warning "Cache cleanup failed: $_" }
