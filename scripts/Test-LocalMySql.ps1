[CmdletBinding()]
param(
    [string]$MySqlBin = (Split-Path (Get-Command mysql.exe).Source -Parent),
    [string]$Test = 'DatabaseSmokeTest,ManualOrderIntegrationTest,AssistantOffIntegrationTest,AgentLoopTest,PolicyComparisonTest,DeepSeekWireContractTest',
    [string]$MavenSettings,
    [switch]$Demo
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$server = Join-Path $MySqlBin 'mysqld.exe'
$maven = (Get-Command mvn.cmd).Source
$tempRoot = (Get-Item -LiteralPath ([IO.Path]::GetTempPath())).FullName.TrimEnd([IO.Path]::DirectorySeparatorChar)
$instanceName = 'aftersales-mysql-' + [guid]::NewGuid().ToString('N')
$instance = Join-Path $tempRoot $instanceName
$serverProcess = $null
$listener = $null
$envNames = @('AFTERSALES_DB_TEST', 'AFTERSALES_DB_URL', 'AFTERSALES_DB_USER', 'AFTERSALES_DB_PASSWORD',
              'SPRING_PROFILES_ACTIVE', 'AFTERSALES_ASSISTANT_MODE')
$previous = @{}
foreach ($name in $envNames) {
    $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}

try {
    New-Item -Path $instance -ItemType Directory | Out-Null
    $data = Join-Path $instance 'data'
    $initSql = Join-Path $instance 'init.sql'
    $errorLog = Join-Path $instance 'mysql.log'
    $dbPassword = [guid]::NewGuid().ToString('N')

    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
    $listener.Start()
    $port = $listener.LocalEndpoint.Port

    & $server --no-defaults "--datadir=$data" "--log-error=$errorLog" --initialize-insecure
    if ($LASTEXITCODE -ne 0) {
        throw "MySQL initialize failed (exit $LASTEXITCODE)."
    }

    @"
ALTER USER 'root'@'localhost' ACCOUNT LOCK;
CREATE DATABASE aftersales_test CHARACTER SET utf8mb4;
CREATE USER 'aftersales_test'@'127.0.0.1' IDENTIFIED BY '$dbPassword';
GRANT ALL PRIVILEGES ON aftersales_test.* TO 'aftersales_test'@'127.0.0.1';
"@ | Set-Content -LiteralPath $initSql -Encoding ascii

    $serverArgs = @(
        '--no-defaults', '--no-monitor', "--datadir=""$data""", "--log-error=""$errorLog""",
        "--init-file=""$initSql""", "--port=$port", '--bind-address=127.0.0.1',
        '--mysqlx=OFF', '--skip-name-resolve'
    )
    $listener.Stop()
    $serverProcess = Start-Process -FilePath $server -ArgumentList $serverArgs -WindowStyle Hidden -PassThru
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    $ready = $false
    do {
        if ($serverProcess.HasExited) {
            throw "The isolated MySQL server exited (code $($serverProcess.ExitCode))."
        }
        $connection = [Net.Sockets.TcpClient]::new()
        try {
            $ready = $connection.ConnectAsync([Net.IPAddress]::Loopback, $port).Wait(250)
        } catch [AggregateException] {
            $ready = $false
        } finally {
            $connection.Dispose()
        }
        if (-not $ready) {
            Start-Sleep -Milliseconds 250
        }
    } until ($ready -or [DateTime]::UtcNow -ge $deadline)
    if (-not $ready) {
        throw 'The isolated MySQL server did not start within 45 seconds.'
    }

    $env:AFTERSALES_DB_URL = "jdbc:mysql://127.0.0.1:$port/aftersales_test?sslMode=DISABLED&allowPublicKeyRetrieval=true"
    $env:AFTERSALES_DB_USER = 'aftersales_test'
    $env:AFTERSALES_DB_PASSWORD = $dbPassword

    if ($Demo) {
        if (-not $env:AFTERSALES_DEMO_PASSWORD) {
            throw 'Set AFTERSALES_DEMO_PASSWORD before starting the demo (at least 12 characters).'
        }
        $env:SPRING_PROFILES_ACTIVE = 'demo'
        if (-not $env:AFTERSALES_ASSISTANT_MODE) {
            $env:AFTERSALES_ASSISTANT_MODE = 'mock'
        }
        $mavenArgs = @('-B', '-ntp', '-DskipTests', 'spring-boot:run')
    } else {
        $env:AFTERSALES_DB_TEST = '1'
        $mavenArgs = @('-B', '-ntp', "-Dtest=$Test", 'test')
    }
    if ($MavenSettings) {
        $mavenArgs = @('-s', (Resolve-Path -LiteralPath $MavenSettings).Path) + $mavenArgs
    }
    Push-Location -LiteralPath $projectRoot
    try {
        & $maven @mavenArgs
        if ($LASTEXITCODE -ne 0) {
            throw "Maven failed (exit $LASTEXITCODE)."
        }
    } finally {
        Pop-Location
    }
} finally {
    if ($listener) {
        $listener.Stop()
    }
    foreach ($name in $envNames) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
    if ($serverProcess -and -not $serverProcess.HasExited) {
        Stop-Process -InputObject $serverProcess -Force
        $serverProcess.WaitForExit()
    }
    if (Test-Path -LiteralPath $instance -PathType Container) {
        $resolved = Get-Item -LiteralPath $instance
        if ($resolved.FullName -eq (Join-Path $tempRoot $instanceName) -and
            $resolved.Parent.FullName -eq $tempRoot -and
            -not ($resolved.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            Remove-Item -LiteralPath $resolved.FullName -Recurse -Force
        }
    }
}
