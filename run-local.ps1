# Runs HaroLaunch without Docker. Needs JDK 21 or newer and Maven.
#   .\run-local.ps1          uses the PostgreSQL database configured in .env
#   .\run-local.ps1 -Demo    brings its own database; nothing else to install or configure
# Set HAROLAUNCH_PORT to use another port than 8080.
param([switch]$Demo)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

# The version is read from the JDK's "release" file. Running "java -version" would print to the error stream, which
# Windows PowerShell 5.1 treats as a failure.
function Get-JdkVersion([string]$JdkHome) {
    if (-not $JdkHome -or -not (Test-Path -LiteralPath (Join-Path $JdkHome 'bin\javac.exe'))) { return 0 }
    $release = Join-Path $JdkHome 'release'
    if (-not (Test-Path -LiteralPath $release)) { return 0 }
    foreach ($line in Get-Content -LiteralPath $release) { if ($line -match '^JAVA_VERSION="?(\d+)') { return [int]$Matches[1] } }
    return 0
}

function Find-Jdk {
    $preferred = @($env:JAVA_HOME)
    $java = Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($java) { $preferred += Split-Path (Split-Path $java.Source) }
    foreach ($candidate in $preferred) { if ((Get-JdkVersion $candidate) -ge 21) { return $candidate } }

    $folders = @("$env:USERPROFILE\.jdks", "$env:ProgramFiles\Eclipse Adoptium", "$env:ProgramFiles\Java", "$env:ProgramFiles\Microsoft",
        "$env:ProgramFiles\Amazon Corretto", "$env:ProgramFiles\Zulu", "$env:ProgramFiles\BellSoft") | Where-Object { Test-Path -LiteralPath $_ }
    $found = @($folders | ForEach-Object { Get-ChildItem -LiteralPath $_ -Directory } |
        ForEach-Object { [pscustomobject]@{ Path = $_.FullName; Version = Get-JdkVersion $_.FullName } } |
        Where-Object { $_.Version -ge 21 } | Sort-Object Version)
    if ($found.Count -gt 0) { return $found[0].Path }
    throw 'HaroLaunch needs JDK 21 or newer. Install it from https://adoptium.net and try again.'
}

function Find-Maven {
    $maven = Get-Command mvn.cmd -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($maven) { return $maven.Source }
    $folders = @($env:MAVEN_HOME, $env:M2_HOME)
    foreach ($parent in "$env:USERPROFILE\tools", "$env:ProgramFiles\Maven", "$env:ProgramFiles\Apache", 'C:\tools') {
        if (Test-Path -LiteralPath $parent) { $folders += (Get-ChildItem -LiteralPath $parent -Directory -Filter 'apache-maven-*' | Sort-Object Name -Descending).FullName }
    }
    foreach ($folder in $folders) {
        if ($folder -and (Test-Path -LiteralPath (Join-Path $folder 'bin\mvn.cmd'))) { return Join-Path $folder 'bin\mvn.cmd' }
    }
    throw 'HaroLaunch needs Maven 3.6.3 or newer. Install it from https://maven.apache.org and add its bin folder to PATH.'
}

$env:JAVA_HOME = Find-Jdk
$maven = Find-Maven

if (Test-Path -LiteralPath '.env') {
    foreach ($line in Get-Content -LiteralPath '.env') {
        if ($line -match '^\s*([^#=\s]+)\s*=(.*)$') { [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2].Trim(), 'Process') }
    }
} elseif (-not $Demo) {
    throw 'Missing .env. Run: Copy-Item .env.example .env, then set JWT_SECRET to a base64 secret containing at least 32 random bytes. Or run .\run-local.ps1 -Demo, which needs no configuration.'
}
if (-not $env:JWT_SECRET -or $env:JWT_SECRET -eq 'replace-this-before-running') {
    if (-not $Demo) { throw 'Set JWT_SECRET in .env to a base64 encoded random value with at least 32 bytes.' }
    Remove-Item Env:\JWT_SECRET -ErrorAction SilentlyContinue # the demo server creates one
}

$port = if ($env:HAROLAUNCH_PORT) { $env:HAROLAUNCH_PORT } else { '8080' }
$goal = if ($Demo) { @('spring-boot:test-run', '-Dspring-boot.run.main-class=com.harolaunch.LocalDemoServer') } else { @('spring-boot:run') }
Write-Host "Starting HaroLaunch at http://localhost:$port with $env:JAVA_HOME. Press Ctrl+C to stop it." -ForegroundColor Cyan
& $maven -q @goal "-Dspring-boot.run.arguments=--server.port=$port"
exit $LASTEXITCODE
