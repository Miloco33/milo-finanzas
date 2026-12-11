param(
    [Parameter(Mandatory)] [string] $SdkRoot,
    [ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9._-]*\.apk$')] [string] $ApkName = 'milo-finanzas-release.apk',
    [switch] $Initialize
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $SdkRoot 'build-tools/36.0.0'
$keytool = Join-Path $env:JAVA_HOME 'bin/keytool.exe'
$signer = Join-Path $tools 'apksigner.bat'
$aligner = Join-Path $tools 'zipalign.exe'
$keyDir = Join-Path $root '.gradle/milo-signing'
$keystore = Join-Path $keyDir 'milo-finanzas.p12'
$secretFile = Join-Path $keyDir 'store.dpapi'
$output = Join-Path $root 'app/build/outputs/apk/release'
$unsigned = Join-Path $output 'app-release-unsigned.apk'
$aligned = Join-Path $output 'app-release-aligned.apk'
$distribution = Join-Path $root 'app/build/distributions'
$signed = Join-Path $distribution $ApkName
$candidate = Join-Path $output 'app-release-candidate.apk'

function Invoke-Checked([string] $File, [string[]] $Arguments) {
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Falló $File ($LASTEXITCODE)" }
}

if (!(Test-Path -LiteralPath $unsigned -PathType Leaf)) { throw 'Primero ejecutá assembleRelease.' }
foreach ($file in @($keytool, $signer, $aligner)) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Herramienta ausente: $file" }
}
if ($Initialize -and (Test-Path -LiteralPath $keyDir)) { throw 'La carpeta de firma ya existe.' }
if (!$Initialize -and (!(Test-Path -LiteralPath $keystore) -or !(Test-Path -LiteralPath $secretFile))) {
    throw 'Falta el material de firma. Recuperá la clave original para firmar actualizaciones.'
}

try {
    if ($Initialize) {
        $null = New-Item -ItemType Directory -Path $keyDir
        $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
        Invoke-Checked icacls.exe @($keyDir, '/inheritance:r', '/grant:r', "*${sid}:(OI)(CI)F", '*S-1-5-18:(OI)(CI)F')
        $bytes = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $env:MILO_RELEASE_STORE_PASSWORD = [Convert]::ToBase64String($bytes)
        [Array]::Clear($bytes, 0, $bytes.Length)
        ConvertTo-SecureString $env:MILO_RELEASE_STORE_PASSWORD -AsPlainText -Force |
            ConvertFrom-SecureString | Set-Content -LiteralPath $secretFile
        Invoke-Checked $keytool @('-genkeypair', '-storetype', 'PKCS12', '-keystore', $keystore,
            '-storepass:env', 'MILO_RELEASE_STORE_PASSWORD', '-alias', 'milo-finanzas',
            '-keyalg', 'RSA', '-keysize', '3072', '-sigalg', 'SHA256withRSA',
            '-validity', '10000', '-dname', 'CN=MILO FINANZAS')
    } else {
        $secret = Get-Content -LiteralPath $secretFile | ConvertTo-SecureString
        $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
        try {
            $env:MILO_RELEASE_STORE_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
        } finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
            $secret.Dispose()
        }
    }
    Invoke-Checked $aligner @('-P', '16', '-f', '4', $unsigned, $aligned)
    Invoke-Checked $signer @('sign', '--ks', $keystore, '--ks-type', 'PKCS12',
        '--ks-key-alias', 'milo-finanzas', '--ks-pass', 'env:MILO_RELEASE_STORE_PASSWORD',
        '--v4-signing-enabled', 'false', '--out', $candidate, $aligned)
    Invoke-Checked $signer @('verify', '--verbose', '--print-certs', '-Werr', $candidate)
    Invoke-Checked $aligner @('-c', '-P', '16', '4', $candidate)
    $null = New-Item -ItemType Directory -Force -Path $distribution
    Move-Item -LiteralPath $candidate -Destination $signed -Force
    Get-FileHash -LiteralPath $signed -Algorithm SHA256
} finally {
    Remove-Item Env:MILO_RELEASE_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $aligned, $candidate -ErrorAction SilentlyContinue
}
