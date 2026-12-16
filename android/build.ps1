# Builds the Garnatah app, and optionally publishes it so every phone updates itself.
#
#   powershell -ExecutionPolicy Bypass -File build.ps1                                   # just build
#   powershell -ExecutionPolicy Bypass -File build.ps1 -Bump -Publish -Notes "What's new"   # new version, sent to all phones
#
#   -Bump     raises the version (1.3 -> 1.4) before building
#   -Publish  uploads the APK + version.json to garnatah.site/app/ over SSH (Tailscale)
param(
  [switch]$Bump,
  [switch]$Publish,
  [string]$Notes = "",
  [string]$Server = $env:GARNATAH_SSH,   # e.g. setx GARNATAH_SSH "u0_a123@100.x.x.x" (kept out of the code)
  [int]$Port = 8022
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

# 1. Android SDK location
$sdk = 'E:\Android'
if (-not (Test-Path "$sdk\platforms\android-35")) { throw "Android SDK not found at $sdk (platforms;android-35 missing)" }
$env:ANDROID_HOME = $sdk
"sdk.dir=$($sdk -replace '\\','\\' -replace ':','\:')" | Set-Content -Encoding ASCII local.properties

# 1b. Java 17 (Temurin). Finds it even if JAVA_HOME/PATH got lost (setx can truncate PATH).
if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
  $jdk = Get-ChildItem "C:\Program Files\Eclipse Adoptium" -Directory -Filter "jdk-17*" -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
  if (-not $jdk) { throw "Java 17 not found. Install Temurin 17 from adoptium.net (with 'Set JAVA_HOME')." }
  $env:JAVA_HOME = $jdk.FullName
  Write-Host "Using Java at $($jdk.FullName)" -ForegroundColor Yellow
}
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

# 2. Version (lives only in app\build.gradle)
$gradleFile = 'app\build.gradle'
$g = Get-Content $gradleFile -Raw
$code = [int]([regex]::Match($g, 'versionCode (\d+)').Groups[1].Value)
$name = [regex]::Match($g, "versionName '([^']+)'").Groups[1].Value
if ($Bump) {
  $code++
  $parts = $name.Split('.')
  $parts[-1] = [string]([int]$parts[-1] + 1)
  $name = $parts -join '.'
  $g = $g -replace 'versionCode \d+', "versionCode $code" -replace "versionName '[^']+'", "versionName '$name'"
  [IO.File]::WriteAllText((Resolve-Path $gradleFile), $g)
  Write-Host "Version raised to $name (code $code)" -ForegroundColor Yellow
}

# 3. Signing key (made once). KEEP garnatah-release.jks + keystore.properties SAFE:
#    phones only accept updates signed with the same key.
if (-not (Test-Path keystore.properties)) {
  Write-Host "Creating your app signing key (one time)..." -ForegroundColor Yellow
  $chars = [char[]]'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
  $pw = -join (1..28 | ForEach-Object { $chars | Get-Random })
  & keytool -genkeypair -v -keystore garnatah-release.jks -alias garnatah -keyalg RSA -keysize 4096 -validity 36500 `
      -dname "CN=Garnatah, O=Garnatah, C=PK" -storepass $pw -keypass $pw | Out-Null
  if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
  @("storeFile=garnatah-release.jks", "storePassword=$pw", "keyAlias=garnatah", "keyPassword=$pw") | Set-Content -Encoding ASCII keystore.properties
  Write-Host "Key created: garnatah-release.jks (back it up together with keystore.properties)" -ForegroundColor Yellow
}

# 4. Build
& .\gradlew.bat assembleRelease
if ($LASTEXITCODE -ne 0) { throw "Build failed (see the messages above)" }

$out = Join-Path $PSScriptRoot "Garnatah-$name.apk"
Copy-Item app\build\outputs\apk\release\app-release.apk $out -Force
$hash = (Get-FileHash $out -Algorithm SHA256).Hash.ToLower()
$size = (Get-Item $out).Length
Write-Host ""
Write-Host "Done: $out" -ForegroundColor Green
Write-Host ("Version {0} (code {1})   Size: {2:N1} MB   SHA-256: {3}" -f $name, $code, ($size / 1MB), $hash)

# 5. Publish: phones see it at https://garnatah.site/app/version.json and update themselves
if ($Publish) {
  if ($Notes -eq "") { $Notes = "Improvements and fixes." }
  $manifest = [ordered]@{
    versionCode = $code; versionName = $name
    url = "/app/Garnatah-$name.apk"; size = $size; sha256 = $hash
    notes = $Notes; published = (Get-Date).ToUniversalTime().ToString("o")
  }
  $json = Join-Path $PSScriptRoot "version.json"
  [IO.File]::WriteAllText($json, ($manifest | ConvertTo-Json))
  if (-not $Server) { throw 'Set the server first: setx GARNATAH_SSH "user@phone-address" (then open a new PowerShell), or pass -Server user@host' }
  Write-Host "Publishing to $Server ..." -ForegroundColor Yellow
  & ssh -p $Port $Server "mkdir -p ~/phonedrive/public/app"
  if ($LASTEXITCODE -ne 0) { throw "SSH to the server failed (is Tailscale on?)" }
  & scp -P $Port $out "${Server}:~/phonedrive/public/app/Garnatah-$name.apk"
  & scp -P $Port $out "${Server}:~/phonedrive/public/Garnatah.apk"
  & scp -P $Port $json "${Server}:~/phonedrive/public/app/version.json"       # last, so phones never see a version whose APK isn't there yet
  if ($LASTEXITCODE -ne 0) { throw "Upload failed" }
  Write-Host "Published $name. Phones will offer the update within 6 hours, or at once via menu > Check for updates." -ForegroundColor Green
}
