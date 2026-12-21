#requires -Version 5.1
<#
Silent install of HHJC Desk (branded RustDesk client) and device enrollment.

Steps: install MSI quietly, wait for the service, verify the locked custom
client options, set a random permanent password, read the device id and POST
{id, hostname, password} to the enroll endpoint with the X-Enroll-Token header.
ASCII only: Windows PowerShell 5.1 reads BOM-less UTF-8 as ANSI.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$InstallerPath,
    [Parameter(Mandatory = $true)][string]$EnrollToken,
    [string]$EnrollUrl = 'https://desk.zoomer.top/api/enroll',
    [switch]$AllowInsecureHttp,
    [string]$ResultPath = 'C:\ProgramData\HHJC\enroll-result.json'
)

$ErrorActionPreference = 'Stop'

$ExpectedServer = 'desk.zoomer.top'
$ExpectedApi = 'https://desk.zoomer.top'
$InstallDir = Join-Path $env:ProgramFiles 'RustDesk'
$Exe = Join-Path $InstallDir 'rustdesk.exe'
$ServiceName = 'HHJC Desk'

function Fail([string]$Message) {
    Write-Host "ERROR: $Message"
    exit 1
}

function Invoke-Client([string[]]$ClientArgs) {
    $out = & $Exe @ClientArgs 2>&1 | Out-String
    return $out.Trim()
}

function New-RandomPassword([int]$Length = 24) {
    $sets = @(
        'ABCDEFGHJKLMNPQRSTUVWXYZ',
        'abcdefghijkmnopqrstuvwxyz',
        '23456789',
        '!@#%^&*-_=+'
    )
    $all = $sets -join ''
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $pick = {
        param([string]$Alphabet)
        $byte = New-Object byte[] 1
        $limit = 256 - (256 % $Alphabet.Length)
        while ($true) {
            $rng.GetBytes($byte)
            if ([int]$byte[0] -lt $limit) {
                return $Alphabet[[int]$byte[0] % $Alphabet.Length]
            }
        }
    }
    $chars = New-Object System.Collections.Generic.List[char]
    foreach ($set in $sets) { $chars.Add((& $pick $set)) }
    while ($chars.Count -lt $Length) { $chars.Add((& $pick $all)) }
    $arr = $chars.ToArray()
    $buf = New-Object byte[] 4
    for ($i = $arr.Length - 1; $i -gt 0; $i--) {
        $rng.GetBytes($buf)
        $j = [int]([BitConverter]::ToUInt32($buf, 0) % [uint32]($i + 1))
        $tmp = $arr[$i]; $arr[$i] = $arr[$j]; $arr[$j] = $tmp
    }
    return -join $arr
}

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = New-Object Security.Principal.WindowsPrincipal($identity)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Fail 'run this script from an elevated PowerShell (Run as administrator).'
}

if (-not (Test-Path -LiteralPath $InstallerPath -PathType Leaf)) {
    Fail "installer not found: $InstallerPath"
}
$InstallerPath = (Resolve-Path -LiteralPath $InstallerPath).Path

$uri = $null
if (-not [Uri]::TryCreate($EnrollUrl, [UriKind]::Absolute, [ref]$uri)) {
    Fail "invalid -EnrollUrl: $EnrollUrl"
}
if ($AllowInsecureHttp) {
    if ($uri.Scheme -ne 'http') { Fail '-AllowInsecureHttp requires an http:// URL.' }
    $hostName = $uri.Host.ToLowerInvariant()
    if (@('127.0.0.1', 'localhost', '::1', '[::1]') -notcontains $hostName) {
        Fail '-AllowInsecureHttp is only allowed for loopback test receivers.'
    }
} elseif ($uri.Scheme -ne 'https') {
    Fail '-EnrollUrl must use https (use -AllowInsecureHttp only for loopback tests).'
}

Write-Host '== 1/6 install'
if (Test-Path -LiteralPath $Exe) {
    Write-Host 'client already installed; skipping install step'
} elseif ($InstallerPath.ToLowerInvariant().EndsWith('.msi')) {
    $msiArgs = @('/i', "`"$InstallerPath`"", '/qn', '/norestart')
    $proc = Start-Process -FilePath 'msiexec.exe' -ArgumentList $msiArgs -Wait -PassThru
    if ($proc.ExitCode -ne 0 -and $proc.ExitCode -ne 3010) {
        Fail "msiexec exited with $($proc.ExitCode)"
    }
} else {
    $proc = Start-Process -FilePath $InstallerPath -ArgumentList '--silent-install' -Wait -PassThru
    if ($proc.ExitCode -ne 0) { Fail "installer exited with $($proc.ExitCode)" }
}

Write-Host '== 2/6 wait for the installed client and service'
$deadline = (Get-Date).AddSeconds(180)
$service = $null
while ($true) {
    $exeReady = Test-Path -LiteralPath $Exe
    $service = Get-Service -ErrorAction SilentlyContinue | Where-Object { $_.Name -eq $ServiceName } | Select-Object -First 1
    if ($exeReady -and $service -and $service.Status -eq 'Running') { break }
    if ((Get-Date) -gt $deadline) {
        $state = 'missing'
        if ($service) { $state = $service.Status }
        Fail "client service did not come up: exe=$exeReady service=$state"
    }
    Start-Sleep -Seconds 2
}

Write-Host '== 3/6 verify the locked custom client options'
$server = Invoke-Client @('--option', 'custom-rendezvous-server')
if ($server -ne $ExpectedServer) { Fail "custom-rendezvous-server is '$server', expected '$ExpectedServer'" }
$api = Invoke-Client @('--option', 'api-server')
if ($api -ne $ExpectedApi) { Fail "api-server is '$api', expected '$ExpectedApi'" }
$key = Invoke-Client @('--option', 'key')
if ([string]::IsNullOrEmpty($key)) { Fail 'key option is empty' }
$direct = Invoke-Client @('--option', 'direct-server')
if ($direct -ne 'N') { Fail "direct-server is '$direct', expected 'N'" }
$lan = Invoke-Client @('--option', 'enable-lan-discovery')
if ($lan -ne 'N') { Fail "enable-lan-discovery is '$lan', expected 'N'" }

# Fallback writes: with override-settings these must be refused without changing values.
Invoke-Client @('--option', 'custom-rendezvous-server', $ExpectedServer) | Out-Null
Invoke-Client @('--option', 'key', $key) | Out-Null
$serverAfter = Invoke-Client @('--option', 'custom-rendezvous-server')
if ($serverAfter -ne $ExpectedServer) { Fail "custom-rendezvous-server changed to '$serverAfter'" }

Write-Host '== 4/6 set permanent password'
$password = New-RandomPassword -Length 24
$setResult = Invoke-Client @('--password', $password)
if ($setResult -ne 'Done!') { Fail "setting permanent password failed: $setResult" }

Write-Host '== 5/6 read device id'
$id = Invoke-Client @('--get-id')
if ($id -notmatch '^\d{6,12}$') { Fail "unexpected device id: '$id'" }

Write-Host '== 6/6 enroll device'
$body = @{
    id       = $id
    hostname = $env:COMPUTERNAME
    password = $password
} | ConvertTo-Json -Compress
$headers = @{ 'X-Enroll-Token' = $EnrollToken }
$enrolled = $false
$lastError = ''
for ($attempt = 1; $attempt -le 3; $attempt++) {
    try {
        $resp = Invoke-WebRequest -Uri $EnrollUrl -Method Post -Headers $headers -ContentType 'application/json' -Body $body -UseBasicParsing -TimeoutSec 30
        if ($resp.StatusCode -ge 200 -and $resp.StatusCode -lt 300) { $enrolled = $true; break }
        $lastError = "HTTP $($resp.StatusCode)"
    } catch {
        $lastError = $_.Exception.Message
        Start-Sleep -Seconds (2 * $attempt)
    }
}
if (-not $enrolled) { Fail "enroll failed after 3 attempts: $lastError" }

$resultDir = Split-Path -Parent $ResultPath
if (-not (Test-Path -LiteralPath $resultDir)) {
    New-Item -ItemType Directory -Path $resultDir -Force | Out-Null
}
$result = [ordered]@{
    enrolled_at  = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
    id           = $id
    hostname     = $env:COMPUTERNAME
    enroll_url   = $EnrollUrl
    password_set = $true
}
$result | ConvertTo-Json | Set-Content -LiteralPath $ResultPath -Encoding ASCII
Write-Host "OK: device id $id enrolled; result written to $ResultPath"
