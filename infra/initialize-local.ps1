$ErrorActionPreference = 'Stop'
$envFile = Join-Path (Split-Path -Parent $PSScriptRoot) '.env'

if (Test-Path -LiteralPath $envFile) {
    Write-Host 'Keeping the existing local environment configuration.'
    return
}

function New-LocalSecret {
    $bytes = New-Object byte[] 24
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $generator.GetBytes($bytes)
        return [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
    } finally {
        $generator.Dispose()
    }
}

$settings = @(
    'MYSQL_DATABASE=ai_buddy'
    'MYSQL_USER=ai_buddy_local'
    "MYSQL_PASSWORD=$(New-LocalSecret)"
    "MYSQL_ROOT_PASSWORD=$(New-LocalSecret)"
    'MYSQL_PORT=3307'
    'REDIS_PORT=6380'
    'RABBITMQ_DEFAULT_USER=ai_buddy_local'
    "RABBITMQ_DEFAULT_PASS=$(New-LocalSecret)"
    'RABBITMQ_PORT=5673'
    'AWS_ACCESS_KEY_ID=ai-buddy-local'
    "AWS_SECRET_ACCESS_KEY=$(New-LocalSecret)"
    'S3_PORT=8333'
    'MAILPIT_SMTP_PORT=1025'
    'MAILPIT_UI_PORT=8025'
)

if ($IsLinux -or $IsMacOS) {
    # Create secrets with owner-only permissions before writing contents.
    & sh -c 'umask 077; set -C; : > "$1"' sh $envFile
    if ($LASTEXITCODE -ne 0) { throw 'Could not create the local environment file safely.' }
    $createMode = [System.IO.FileMode]::Truncate
} else {
    $createMode = [System.IO.FileMode]::CreateNew
}
$stream = [System.IO.File]::Open($envFile, $createMode, [System.IO.FileAccess]::Write)
try {
    $writer = New-Object System.IO.StreamWriter($stream)
    try {
        $writer.WriteLine(($settings -join "`n"))
    } finally {
        $writer.Dispose()
    }
} finally {
    $stream.Dispose()
}
Write-Host 'Created local-only environment configuration.'
