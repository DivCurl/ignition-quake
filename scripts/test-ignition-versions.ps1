# test-ignition-versions.ps1
# Install the module on one or more Ignition versions in Docker and smoke-test each one: start
# page, health, the client and game data, a single-player game played in headless Chrome with
# GLQuake and with the software renderer, and a deathmatch hosted and joined by its link. Prints a
# summary table for the README's compatibility section.
# Windows PowerShell 5.1 or PowerShell 7; same behavior as test-ignition-versions.sh.
#
#   powershell -ExecutionPolicy Bypass -File scripts\test-ignition-versions.ps1 <version>... [options]
#
#   e.g.  scripts\test-ignition-versions.ps1 8.3.0 8.3.1
#
# Options:
#   -Port PORT      host port for the test gateways (default 18100)
#   -Seconds N      how long to play each game (default 15)
#   -Keep           keep each gateway running afterwards (default: delete it)
#   -Modl FILE      module to test (default: newest ignition-module\build\quake-perspective-v*.modl)
#   -Signed         test the newest -signed.modl
#
# Each version runs in its own container, quake-test-<version>, one after another; an existing
# container of that name is deleted. Images not yet on this machine are downloaded (about 1.5 GB
# each). The smoke test (scripts\lib\SmokeTest.java) needs Java 11 or later on the PATH and Google
# Chrome ($env:CHROME for another place or browser).

param(
    [Parameter(Mandatory = $true, Position = 0, ValueFromRemainingArguments = $true)][string[]]$Versions,
    [int]$Port = 18100,
    [int]$Seconds = 15,
    [switch]$Keep,
    [string]$Modl,
    [switch]$Signed
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'lib\Gateway.ps1')

Assert-Docker
if (-not (Get-Command java -ErrorAction SilentlyContinue)) { Stop-WithError 'java not found on the PATH (needed for the smoke test)' }
$modlFile = Find-Modl $Modl $Signed.IsPresent
Write-Host "Module: $(Split-Path $modlFile -Leaf)"
$smoke = Join-Path $PSScriptRoot 'lib\SmokeTest.java'
$browserCheck = Join-Path $PSScriptRoot 'lib\BrowserCheck.java'
$setup = Join-Path $PSScriptRoot 'setup-ignition-container.ps1'

$rows = @()
$failed = 0
foreach ($v in $Versions) {
    $name = 'quake-test-' + ($v -replace '[^A-Za-z0-9]', '-')
    Write-Host ''
    Write-Host "=== Ignition $v ($name, port $Port) ==="
    # Another container on the port would stop this one starting (its own old container is replaced)
    $ErrorActionPreference = 'Continue'
    $busy = @(& docker ps --filter "publish=$Port" --format '{{.Names}}' 2>$null | Where-Object { $_ -and $_ -ne $name })
    $ErrorActionPreference = 'Stop'
    if ($busy.Count -gt 0) { Stop-WithError "port $Port is in use by container '$($busy[0])' (docker rm -f $($busy[0]), or use -Port)" }
    $t0 = Get-Date
    & $setup $name -Image $v -Port $Port -Modl $modlFile -Signed:$Signed -Yes
    if ($LASTEXITCODE -ne 0) {
        $rows += "| Ignition $v | Fail | Module did not start (docker logs $name) |"
        $failed++
        if (-not $Keep) { Invoke-DockerQuiet rm -f $name | Out-Null }
        continue
    }

    $ErrorActionPreference = 'Continue'
    $jreLine = & docker exec $name sh -c "$script:Ign/lib/runtime/jre-nix/bin/java -version 2>&1" | Select-Object -First 1
    $jre = if ("$jreLine" -match 'version "([^"]+)"') { $Matches[1] } else { '?' }
    $smokeArgs = @("http://127.0.0.1:$Port", $Seconds, $browserCheck)
    if ($env:CHROME) { $smokeArgs += $env:CHROME }
    $out = & java $smoke @smokeArgs 2>&1 | ForEach-Object { "$_" }
    $rc = $LASTEXITCODE
    # Errors and exceptions the module logged during the run
    $errors = @(& docker logs $name 2>&1 | ForEach-Object { "$_" } |
        Where-Object { $_ -match 'Quake|quake' -and $_ -match '\| E \[|Exception' }).Count
    $ErrorActionPreference = 'Stop'

    $out | Where-Object { $_ -notmatch '^RESULT' } | ForEach-Object { Write-Host $_ }
    Write-Host "  module errors in the gateway log: $errors"
    $result = @{}
    $resultLine = $out | Where-Object { $_ -match '^RESULT' } | Select-Object -Last 1
    if ($resultLine) {
        foreach ($kv in ($resultLine -split ' ')) { if ($kv -match '^(\w+)=(.*)$') { $result[$Matches[1]] = $Matches[2] } }
    }
    $build = if ($result['ignition']) { $result['ignition'] -replace '_', ' ' } else { $v }
    $gw = "Ignition $build gateway (Docker, Linux, Java $jre)"
    if ($rc -eq 0 -and $errors -eq 0) {
        $rows += "| $gw | Tested | Smoke test passed: single player in the start map after $($result['gl']) s (GLQuake) and $($result['soft']) s (software), a deathmatch joined by link after $($result['join']) s |"
    } else {
        $rows += "| $gw | Fail | See the output above; $errors module errors logged |"
        $failed++
    }
    Write-Host ("  took {0:N0}s" -f ((Get-Date) - $t0).TotalSeconds)
    if ($Keep) {
        Write-Host "  kept: http://127.0.0.1:$Port/system/quake (docker rm -f $name to remove)"
        $Port++   # the next one needs its own port
    } else {
        Invoke-DockerQuiet rm -f $name | Out-Null
    }
}

Write-Host ''
Write-Host '| Gateway | Status | Notes |'
Write-Host '|---|---|---|'
$rows | ForEach-Object { Write-Host $_ }
if ($failed -gt 0) {
    Write-Host ''
    Write-Host -ForegroundColor Red "$failed version(s) failed."
    exit 1
}
