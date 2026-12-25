# Garnatah for Windows: build the app and its installer, and optionally publish it to the server.
#
#   powershell -ExecutionPolicy Bypass -File build-windows.ps1                 # build dist\Garnatah-Setup-<ver>.exe
#   powershell -ExecutionPolicy Bypass -File build-windows.ps1 -Bump -Publish -Notes "What's new"
#
# Needs (one-time installs):
#   .NET 8 SDK (x64)  https://dotnet.microsoft.com/download/dotnet/8.0
#   Inno Setup 6 or 7 https://jrsoftware.org/isdl.php
# The version lives only in version.txt. -Publish uploads to the phone and updates https://garnatah.site/app/windows.json,
# which the sign-in page's "Windows" button and the app's own update check both read.

param(
  [switch]$Bump,
  [switch]$Publish,
  [string]$Notes = "",
  [string]$Server = $env:GARNATAH_SSH,   # e.g. setx GARNATAH_SSH "u0_a123@100.x.x.x" (kept out of the code)
  [int]$Port = 8022
)
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

# 1. Tools
if (-not (Get-Command dotnet -ErrorAction SilentlyContinue)) {
  $dn = "$env:ProgramFiles\dotnet\dotnet.exe"
  if (Test-Path $dn) { $env:Path = "$env:ProgramFiles\dotnet;$env:Path" }
  else { throw "The .NET 8 SDK isn't installed. Get the x64 SDK from https://dotnet.microsoft.com/download/dotnet/8.0, then open a new PowerShell." }
}
# Inno Setup 6 or 7, wherever the installer put it (newest first).
$iscc = @("$env:ProgramFiles", "${env:ProgramFiles(x86)}", "$env:LOCALAPPDATA\Programs") |
  Where-Object { $_ -and (Test-Path $_) } |
  ForEach-Object { Get-ChildItem $_ -Directory -Filter "Inno Setup*" -ErrorAction SilentlyContinue } |
  Sort-Object Name -Descending |
  ForEach-Object { Join-Path $_.FullName "ISCC.exe" } |
  Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $iscc) { throw "Inno Setup isn't installed. Get it from https://jrsoftware.org/isdl.php (default options), then run this again." }
Write-Host "Using $iscc" -ForegroundColor DarkGray

# 2. Version (lives only in version.txt)
$ver = (Get-Content version.txt -Raw).Trim()
if ($Bump) {
  $p = $ver.Split(".")
  $ver = "{0}.{1}.{2}" -f $p[0], $p[1], ([int]$p[2] + 1)
  [IO.File]::WriteAllText((Join-Path $PSScriptRoot "version.txt"), $ver)
  Write-Host "Version raised to $ver" -ForegroundColor Yellow
}

# 3. Build the app into .\publish
$pub = Join-Path $PSScriptRoot "publish"
if (Test-Path $pub) { Remove-Item -Recurse -Force $pub }
& dotnet build GarnatahDesktop.csproj -c Release -nologo ("/p:Version=" + $ver) -o $pub
if ($LASTEXITCODE -ne 0) { throw "App build failed (see the messages above)" }

# 4. Build the installer into .\dist
& $iscc ("/DAppVersion=" + $ver) ("/DSourceDir=" + $pub) "installer\garnatah.iss"
if ($LASTEXITCODE -ne 0) { throw "Installer build failed (see the messages above)" }

$out = Join-Path $PSScriptRoot ("dist\Garnatah-Setup-" + $ver + ".exe")
$hash = (Get-FileHash $out -Algorithm SHA256).Hash.ToLower()
$size = (Get-Item $out).Length
Write-Host ""
Write-Host "Done: $out" -ForegroundColor Green
Write-Host ("Version {0}   Size: {1:N1} MB   SHA-256: {2}" -f $ver, ($size / 1MB), $hash)

# 5. Publish: the sign-in page and installed apps read https://garnatah.site/app/windows.json
if ($Publish) {
  if (-not $Server) { throw 'Set the server first: setx GARNATAH_SSH "user@phone-address" (then open a new PowerShell), or pass -Server user@host' }
  if ($Notes -eq "") { $Notes = "Improvements and fixes." }
  $manifest = [ordered]@{
    versionName = $ver
    url = "/app/Garnatah-Setup-$ver.exe"; size = $size; sha256 = $hash
    notes = $Notes; published = (Get-Date).ToUniversalTime().ToString("o")
  }
  $json = Join-Path $PSScriptRoot "dist\windows.json"
  [IO.File]::WriteAllText($json, ($manifest | ConvertTo-Json), (New-Object System.Text.UTF8Encoding $false))
  Write-Host "Publishing to $Server ..." -ForegroundColor Yellow
  & ssh -p $Port $Server "mkdir -p ~/phonedrive/public/app"
  if ($LASTEXITCODE -ne 0) { throw "SSH to the server failed (is Tailscale on?)" }
  & scp -P $Port $out ($Server + ":~/phonedrive/public/app/Garnatah-Setup-" + $ver + ".exe")
  & scp -P $Port $out ($Server + ":~/phonedrive/public/app/Garnatah-Setup.exe")
  & scp -P $Port $json ($Server + ":~/phonedrive/public/app/windows.json")     # last, so nobody sees a version whose installer isn't there yet
  if ($LASTEXITCODE -ne 0) { throw "Upload failed" }
  Write-Host "Published $ver. The sign-in page now offers it, and installed apps will offer the update." -ForegroundColor Green
}
