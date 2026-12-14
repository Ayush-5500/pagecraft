# Builds the Pagecraft APK without Android Studio or Gradle.
# Needs: JDK 17, Android SDK build-tools 34 and platform android-34.
# Usage (PowerShell, from this folder):
#   .\build.ps1 -KeyStore "C:\path\to\pagecraft.jks" -KsPass "<password>"
# Always sign with the same pagecraft.jks: a different key cannot update the installed app.
param(
  [Parameter(Mandatory=$true)][string]$KeyStore,
  [Parameter(Mandatory=$true)][string]$KsPass,
  [int]$VersionCode = 1,
  [string]$VersionName = "1.0",
  [string]$Sdk = "$env:USERPROFILE\Android\Sdk",
  [string]$Jdk = "C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot\bin"
)
# Exit codes are checked after each tool (tools write notes to stderr, which "Stop" would treat as failure)
$ErrorActionPreference = "Continue"
$root = $PSScriptRoot
Set-Location $root
$bt = "$Sdk\build-tools\34.0.0"
$jar = "$Sdk\platforms\android-34\android.jar"
$b = Join-Path $root "build"
if (Test-Path $b) { Remove-Item -Recurse -Force $b -ErrorAction Stop }
New-Item -ItemType Directory -Force "$b\gen","$b\classes","$b\dex" | Out-Null

& "$bt\aapt2.exe" compile --dir res -o "$b\res.zip"; if ($LASTEXITCODE) { throw "aapt2 compile" }
& "$bt\aapt2.exe" link -o "$b\base.apk" -I $jar --manifest AndroidManifest.xml --java "$b\gen" "$b\res.zip" `
  --min-sdk-version 26 --target-sdk-version 34 --version-code $VersionCode --version-name $VersionName
if ($LASTEXITCODE) { throw "aapt2 link" }

$srcs = Get-ChildItem -Recurse -Filter *.java src, "$b\gen" | ForEach-Object { $_.FullName }
& "$Jdk\javac.exe" -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath $jar -classpath "$bt\core-lambda-stubs.jar" -d "$b\classes" $srcs
if ($LASTEXITCODE) { throw "javac" }
& "$Jdk\jar.exe" cf "$b\classes.jar" -C "$b\classes" .
if ($LASTEXITCODE) { throw "jar" }
& "$bt\d8.bat" --release --min-api 26 --lib $jar --output "$b\dex" "$b\classes.jar"
if ($LASTEXITCODE) { throw "d8" }

Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$z = [System.IO.Compression.ZipFile]::Open("$b\base.apk", "Update")
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, "$b\dex\classes.dex", "classes.dex", "Optimal") | Out-Null
$z.Dispose()

& "$bt\zipalign.exe" -f -p 4 "$b\base.apk" "$b\aligned.apk"; if ($LASTEXITCODE) { throw "zipalign" }
$out = Join-Path $root "Pagecraft_v$VersionName.apk"
& "$Jdk\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $KeyStore --ks-key-alias pagecraft `
  --ks-pass "pass:$KsPass" --key-pass "pass:$KsPass" --out $out "$b\aligned.apk"
if ($LASTEXITCODE) { throw "apksigner" }
& "$Jdk\java.exe" -jar "$bt\lib\apksigner.jar" verify $out
if ($LASTEXITCODE) { throw "verify" }
Write-Host "Built $out"
