# Compile a single release matrix, then sign the copies with the existing release key outside this script.
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^[0-9]{1,9}(?:\.[0-9]{1,9}){1,3}(?:-(alpha|beta|rc)(?:[.-]?[0-9]{1,9})?)?$')]
    [string] $Version,
    [Parameter(Mandatory)]
    [ValidateRange(1,2100000000)]
    [int] $VersionCode,
    [switch] $Offline
)

$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
try {
    $output = "app/build/updates/$Version-$VersionCode/unsigned"
    New-Item -Path $output -ItemType Directory -Force | Out-Null
    $common = @("-PreaderVersion=$Version", "-PreaderVersionCode=$VersionCode", ':app:assembleRelease', '--console=plain')
    if ($Offline) { $common += '--offline' }
    $editions = @(
        @{ Name = 'candyreader.apk'; Abi = 'universal'; Adblock = 'false'; Full = 'false' },
        @{ Name = 'candyreader_adblock_arm64.apk'; Abi = 'arm64'; Adblock = 'true'; Full = 'false' },
        @{ Name = 'candyreader_all_arm64.apk'; Abi = 'arm64'; Adblock = 'true'; Full = 'true' }
    )
    foreach ($edition in $editions) {
        $name = $edition.Name
        Write-Host "Building $name"
        & .\gradlew.bat @common "-PupdateAbi=$($edition.Abi)" "-Padblock=$($edition.Adblock)" `
            '-PofflineOcr=false' "-PchineseOcr=$($edition.Full)" "-PofflineTranslate=$($edition.Full)"
        if ($LASTEXITCODE -ne 0) { throw "Build failed for $name" }
        Copy-Item -LiteralPath "app/build/outputs/apk/release/$name" -Destination "$output/$name"
    }
    Get-ChildItem -LiteralPath $output -Filter '*.apk' | Select-Object FullName, Length
} finally {
    Pop-Location
}
