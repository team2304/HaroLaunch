$ErrorActionPreference = 'Stop'

if (-not (Test-Path '.env')) {
    throw 'Missing .env. Run: Copy-Item .env.example .env, then set JWT_SECRET to a base64 secret containing at least 32 random bytes.'
}

$javaCommand = Get-Command java -ErrorAction SilentlyContinue
if (-not $javaCommand) { throw 'Install JDK 21 and add java to PATH.' }
$javaVersion = (& java -version 2>&1 | Out-String)
if ($javaVersion -notmatch '(?:version |openjdk )"?(\d+)') { throw 'Could not determine the Java version.' }
if ([int]$Matches[1] -lt 21) { throw "HaroLaunch requires JDK 21. Found Java $($Matches[1])." }
if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) { throw 'Install Maven 3.6.3 or newer and add mvn to PATH.' }

Get-Content '.env' | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
    }
}
if (-not $env:JWT_SECRET -or $env:JWT_SECRET -eq 'replace-this-before-running') {
    throw 'Set JWT_SECRET in .env to a base64 encoded random value with at least 32 bytes.'
}

mvn spring-boot:run
