# One command (Windows PowerShell): compile -> tests -> sample portfolio -> 50k-bond benchmark -> summary.
# Needs only a JDK 17+ (javac + java). No Maven/Gradle, no downloads, no network.
$ErrorActionPreference = "Stop"
Set-Location -Path $PSScriptRoot

if (-not (Get-Command javac -ErrorAction SilentlyContinue)) {
    Write-Error "javac not found. Install a JDK 17 or newer (e.g. Temurin) and reopen the terminal."
    exit 127
}
if (Test-Path out) { Remove-Item -Recurse -Force out }
New-Item -ItemType Directory -Path out | Out-Null

# relative, forward-slash paths: safe even when the project folder contains spaces
(Get-ChildItem -Recurse -Path src,tests -Filter *.java | Resolve-Path -Relative) -replace '\\', '/' |
    Set-Content -Encoding ascii -Path out/sources.txt

javac --release 17 -encoding UTF-8 -Xlint:all -d out "@out/sources.txt"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

java -cp out com.yubi.bond.Main @args
exit $LASTEXITCODE
