<#
.SYNOPSIS
    Fast local release script (Option A): uploads already-built debug APK to GitHub Releases
    and updates ota/version.json with [skip ci] in ~5-10 seconds.
#>
$ErrorActionPreference = "Stop"
$RepoRoot = Resolve-Path "$PSScriptRoot\.."
Set-Location $RepoRoot

if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
    throw "GitHub CLI (gh) is not installed. Install via: winget install GitHub.cli"
}

$apk = Get-ChildItem -Path "app\build\outputs\apk\debug" -Filter "*.apk" -Recurse | Select-Object -First 1
if (-not $apk) {
    throw "No debug APK found. Run .\gradlew.bat :app:assembleDebug first."
}

$gradle = Get-Content "app\build.gradle.kts" -Raw
if ($gradle -match 'versionCode\s*=\s*(\d+)') { $versionCode = [int]$Matches[1] } else { throw "versionCode not found" }
if ($gradle -match 'versionName\s*=\s*"([^"]+)"') { $versionName = $Matches[1] } else { throw "versionName not found" }

$sha256 = (Get-FileHash $apk.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
$tag = "v$versionName"
$uploadApk = Join-Path $env:TEMP "NothingLyrics-arm64.apk"
Copy-Item $apk.FullName $uploadApk -Force

Write-Host "Publishing $tag (versionCode $versionCode)..."
$prevEap = $ErrorActionPreference
$ErrorActionPreference = "Continue"
$null = gh release view $tag 2>&1
$releaseExists = ($LASTEXITCODE -eq 0)
$ErrorActionPreference = $prevEap
if ($releaseExists) {
    gh release upload $tag $uploadApk --clobber
} else {
    gh release create $tag $uploadApk --title "Nothing Lyrics $tag" --notes "Local fast release (versionCode $versionCode)." --latest
}
if ($LASTEXITCODE -ne 0) { throw "gh release failed. Run 'gh auth login' first." }

$manifest = @"
{
  "versionCode": $versionCode,
  "versionName": "$versionName",
  "apkUrl": "https://github.com/harshwar/NothingLyrics/releases/download/$tag/NothingLyrics-arm64.apk",
  "sha256": "$sha256"
}
"@
Set-Content -Path "ota\version.json" -Value $manifest -Encoding UTF8

git add ota/version.json
git diff --cached --quiet ota/version.json
if ($LASTEXITCODE -ne 0) {
    git commit -m "Update OTA manifest to $tag [skip ci]"
    git pull --rebase origin nothing-lyrics
    git push origin HEAD:nothing-lyrics
}
Write-Host "Done! $tag is live."
