# Downloads the KuroLab mascot SVGs (idle/typing/thinking/done/pet/action) into
# app/src/main/assets/stickers so the module can bundle them.
#
# KuroLab mascot artwork is (c) KuroLab, licensed for personal, non-commercial
# use only and may not be redistributed/bundled in distributed products without
# written permission. The stickers are therefore NOT committed to this project:
# run this script locally on your own machine before building.
param(
    [string]$Ref = "main",
    [string[]]$Mascots = @(
        "jade-dragon", "fire-phoenix", "space-astronaut", "wise-owl", "moon-witch",
        "fox-chibi", "sakura-bunny", "ocean-shark", "gangster-pawn", "ice-penguin",
        "ai-robot", "black-cat", "noel-snowman", "tet-lion", "code-cat",
        "pixel-knight", "cloud-whale", "halloween-pumpkin", "midautumn-carp",
        "valentine-cupid", "summer-corgi", "onsen-capybara", "matcha-panda",
        "saigon-coffee"
    )
)
$ErrorActionPreference = "Stop"
$Stages = @("idle", "typing", "thinking", "done", "pet", "action")
$root = Split-Path -Parent $PSScriptRoot
$dest = Join-Path $root "app\src\main\assets\stickers"
$base = "https://raw.githubusercontent.com/DatNguyen0909/KuroLab/$Ref/stickers"

$curl = Get-Command curl.exe -ErrorAction SilentlyContinue
$downloaded = 0
$skipped = 0
foreach ($m in $Mascots) {
    $dir = Join-Path $dest $m
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    foreach ($s in $Stages) {
        $out = Join-Path $dir "$s.svg"
        if ((Test-Path $out) -and ((Get-Item $out).Length -gt 100)) { $skipped++; continue }
        $url = "$base/$m/$s.svg"
        if ($curl) {
            & $curl.Source -fsSL --retry 3 --max-time 30 -o $out $url
            if ($LASTEXITCODE -ne 0) { throw "Failed to download $url" }
        } else {
            Invoke-WebRequest -Uri $url -OutFile $out -UseBasicParsing
        }
        $downloaded++
    }
}
Write-Output "stickers: downloaded=$downloaded skipped=$skipped -> $dest"
