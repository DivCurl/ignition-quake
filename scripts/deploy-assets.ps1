# deploy-assets.ps1
# Copy the game data (paks and music) and the optional start page logos into a running test
# gateway's user-lib/quake/. Windows PowerShell 5.1 or PowerShell 7; same behavior as
# deploy-assets.sh.
#
#   powershell -ExecutionPolicy Bypass -File scripts\deploy-assets.ps1 <container-name> [-Data DIR] [-Branding DIR]
#
#   -Data DIR       game data in the standard layout (default assets\quake-data; create it with
#                   scripts\import-game-data.ps1)
#   -Branding DIR   optional start page logos (default assets\branding; up to 3 images)
#
# New games use the new data at once; no restart is needed.

param(
    [Parameter(Mandatory = $true, Position = 0)][string]$Name,
    [string]$Data,
    [string]$Branding
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'lib\Gateway.ps1')
if (-not $Data) { $Data = Join-Path $script:RepoRoot 'assets\quake-data' }
if (-not $Branding) { $Branding = Join-Path $script:RepoRoot 'assets\branding' }

Assert-Docker
Assert-Container $Name
Copy-GameData $Name $Data
Copy-Branding $Name $Branding
