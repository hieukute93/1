# Supplies the KuroLab mascot SVGs (48 states each) into app/src/main/assets/stickers
# so the module can bundle them.
#
# Sources, in order:
#   1. -LocalSource (or $env:KUROLAB_PETS_DIR): a local 48-state pack, e.g. the
#      kurolab OpenCode plugin's pets/ directory (<pet>/<state>.svg).
#   2. KuroLab GitHub raw (tools' $Ref) — currently only ships the 6 base stages
#      (idle/typing/thinking/done/pet/action), used to fill any gap.
#
# KuroLab mascot artwork is (c) KuroLab, licensed for personal, non-commercial
# use only and may not be redistributed/bundled in distributed products without
# written permission. The stickers are therefore NOT committed to this project:
# run this script locally on your own machine before building.
param(
    [string]$Ref = "main",
    [string]$LocalSource = "",
    [string[]]$Mascots = @(
        "jade-dragon", "fire-phoenix", "space-astronaut", "wise-owl", "moon-witch",
        "fox-chibi", "sakura-bunny", "ocean-shark", "gangster-pawn", "ice-penguin",
        "ai-robot", "black-cat", "noel-snowman", "tet-lion", "code-cat",
        "pixel-knight", "cloud-whale", "halloween-pumpkin", "midautumn-carp",
        "valentine-cupid", "summer-corgi", "onsen-capybara", "matcha-panda",
        "saigon-coffee"
    ),
    # Mirrors PetProtocol.STAGES — keep the two lists in sync.
    [string[]]$Stages = @(
        "idle", "typing", "thinking", "done", "pet", "action",
        "angry", "bored", "chill", "confused", "curious", "deadpan", "dizzy",
        "error", "excited", "focused", "giggle", "glitch", "hungry", "love",
        "sad", "scared", "shy", "sleepy", "smug", "sneeze", "surprised",
        "troll", "victory", "wink",
        "walk", "run", "jump", "fall", "skate", "surf", "fly", "hover",
        "jetpack", "rocket", "teleport", "wormhole", "portal", "cloud-ride",
        "broom", "patrol", "tiptoe", "loading"
    )
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dest = Join-Path $root "app\src\main\assets\stickers"
$base = "https://raw.githubusercontent.com/DatNguyen0909/KuroLab/$Ref/stickers"

if (-not $LocalSource) { $LocalSource = $env:KUROLAB_PETS_DIR }

$curl = Get-Command curl.exe -ErrorAction SilentlyContinue
$copied = 0
$downloaded = 0
$skipped = 0
$missing = 0
foreach ($m in $Mascots) {
    $dir = Join-Path $dest $m
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    $srcDir = if ($LocalSource) { Join-Path $LocalSource $m } else { $null }
    foreach ($s in $Stages) {
        $out = Join-Path $dir "$s.svg"
        if ((Test-Path $out) -and ((Get-Item $out).Length -gt 100)) { $skipped++; continue }

        # 1) local 48-state pack
        if ($srcDir -and (Test-Path (Join-Path $srcDir "$s.svg"))) {
            Copy-Item (Join-Path $srcDir "$s.svg") $out -Force
            $copied++
            continue
        }

        # 2) KuroLab GitHub raw (base stages)
        $url = "$base/$m/$s.svg"
        $ok = $false
        if ($curl) {
            & $curl.Source -fsSL --retry 3 --max-time 30 -o $out $url
            $ok = ($LASTEXITCODE -eq 0)
        } else {
            try {
                Invoke-WebRequest -Uri $url -OutFile $out -UseBasicParsing
                $ok = $true
            } catch { $ok = $false }
        }
        if ($ok) { $downloaded++ } else {
            Remove-Item $out -Force -ErrorAction SilentlyContinue
            $missing++
        }
    }
}
Write-Output "stickers: copied=$copied downloaded=$downloaded skipped=$skipped missing=$missing -> $dest"
if ($missing -gt 0) {
    Write-Output "NOTE: $missing sticker(s) not found (GitHub only ships the 6 base stages)."
    if (-not $LocalSource) { Write-Output "      Pass -LocalSource <pack dir> or set KUROLAB_PETS_DIR for the full 48-state pack." }
}
