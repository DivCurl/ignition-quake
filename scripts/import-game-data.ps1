# import-game-data.ps1
# Copy Quake game data from an install into the standard layout the module uses.
# Windows PowerShell 5.1 or PowerShell 7; same behavior as import-game-data.sh.
#
#   powershell -ExecutionPolicy Bypass -File scripts\import-game-data.ps1 <your Quake folder> [destination]
#
# The destination (default assets\quake-data, gitignored) gets exactly what belongs in a
# gateway's user-lib\quake\ folder, with lower-case names:
#
#   id1\        pak0.pak, pak1.pak, music\track02.ogg ...   (pak0.pak required)
#   hipnotic\   pak0.pak, music\...                          (Mission Pack 1, optional)
#   rogue\      pak0.pak, music\...                          (Mission Pack 2, optional)
#
# Folder and file names may be in any case in the source. CD music is taken from <game>\music,
# or from rerelease\<game>\music where the 2021 re-release keeps it. Only .pak files and
# trackNN.ogg/.mp3 files are copied; the re-release's own paks (a newer format) are not.

param(
    [Parameter(Mandatory = $true, Position = 0)][string]$Source,
    [Parameter(Position = 1)][string]$Destination
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path -LiteralPath $Source -PathType Container)) {
    Write-Host -ForegroundColor Red "ERROR: not a folder: $Source"
    exit 1
}
$Source = (Resolve-Path -LiteralPath $Source).Path
if (-not $Destination) { $Destination = Join-Path (Split-Path $PSScriptRoot -Parent) 'assets\quake-data' }

# Subfolder of $Dir named $Name in any case, or $null.
function Get-SubDir([string]$Dir, [string]$Name) {
    if (-not $Dir) { return $null }
    Get-ChildItem -LiteralPath $Dir -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -ieq $Name } | Select-Object -First 1
}

foreach ($game in 'id1', 'hipnotic', 'rogue') {
    $gdir = Get-SubDir $Source $game
    if (-not $gdir) { continue }
    $paks = @(Get-ChildItem -LiteralPath $gdir.FullName -File | Where-Object { $_.Name -match '^pak[0-9]\.pak$' })
    if ($paks.Count -eq 0) { continue }
    $out = Join-Path $Destination $game
    New-Item -ItemType Directory -Force -Path $out | Out-Null
    foreach ($p in $paks) { Copy-Item -LiteralPath $p.FullName -Destination (Join-Path $out $p.Name.ToLowerInvariant()) -Force }

    # CD music: <game>\music, else rerelease\<game>\music
    $music = Get-SubDir $gdir.FullName 'music'
    if (-not $music) {
        $re = Get-SubDir $Source 'rerelease'
        if ($re) {
            $rg = Get-SubDir $re.FullName $game
            if ($rg) { $music = Get-SubDir $rg.FullName 'music' }
        }
    }
    $tracks = 0
    if ($music) {
        $files = @(Get-ChildItem -LiteralPath $music.FullName -File | Where-Object { $_.Name -match '^track[0-9][0-9]\.(ogg|mp3)$' })
        if ($files.Count -gt 0) {
            $mout = Join-Path $out 'music'
            New-Item -ItemType Directory -Force -Path $mout | Out-Null
            foreach ($f in $files) { Copy-Item -LiteralPath $f.FullName -Destination (Join-Path $mout $f.Name.ToLowerInvariant()) -Force }
            $tracks = $files.Count
        }
    }
    Write-Host "${game}: $($paks.Count) pak(s), $tracks music track(s)"
}

$pak0 = Join-Path $Destination 'id1\pak0.pak'
if (-not (Test-Path -LiteralPath $pak0)) {
    Write-Host -ForegroundColor Red "ERROR: no id1\pak0.pak found under $Source"
    exit 1
}

# Name the version from the paks' checksums
$v = if ((Get-FileHash -LiteralPath $pak0 -Algorithm MD5).Hash -ieq '5906e5998fc3d896ddaf5e6a62e03abb') { 'Quake 1.06 pak0' } else { 'unrecognized pak0 (not 1.06; may still work)' }
$pak1 = Join-Path $Destination 'id1\pak1.pak'
if (Test-Path -LiteralPath $pak1) {
    if ((Get-FileHash -LiteralPath $pak1 -Algorithm MD5).Hash -ieq 'd76b3e5678f0b64ac74ce5e340e6a685') { $v += ', registered pak1: full game' }
    else { $v += ', unrecognized pak1' }
} else {
    $v += ', no pak1: shareware episode only'
}
Write-Host "Imported into ${Destination}: $v"
