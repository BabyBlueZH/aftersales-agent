[CmdletBinding()]
param(
    [string]$MySqlBin = (Split-Path (Get-Command mysql.exe).Source -Parent),
    [string]$Test = 'DatabaseSmokeTest,ManualOrderIntegrationTest,AssistantOffIntegrationTest,AgentLoopTest,PolicyComparisonTest,DeepSeekWireContractTest',
    [string]$MavenSettings,
    [switch]$Demo,
    [ValidateSet('mock', 'deepseek')]
    [string]$BrowserCheck,
    [string]$ChromiumPath = "$env:ProgramFiles\Google\Chrome\Application\chrome.exe"
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
if ((Get-Location).Path -ne $projectRoot) {
    throw 'Run this script from the project root.'
}
if ($Demo -and $BrowserCheck) {
    throw 'Choose either -Demo or -BrowserCheck.'
}
if ($BrowserCheck -eq 'deepseek' -and -not (Test-Path Env:DEEPSEEK_API_KEY)) {
    throw 'DEEPSEEK_API_KEY is not present in the current process environment.'
}
$server = Join-Path $MySqlBin 'mysqld.exe'
$maven = (Get-Command mvn.cmd).Source
$tempRoot = (Get-Item -LiteralPath ([IO.Path]::GetTempPath())).FullName.TrimEnd([IO.Path]::DirectorySeparatorChar)
$instanceName = 'aftersales-mysql-' + [guid]::NewGuid().ToString('N')
$instance = Join-Path $tempRoot $instanceName
$serverProcess = $null
$webProcess = $null
$listener = $null
$envNames = @('AFTERSALES_DB_TEST', 'AFTERSALES_DB_URL', 'AFTERSALES_DB_USER', 'AFTERSALES_DB_PASSWORD',
              'SPRING_PROFILES_ACTIVE', 'AFTERSALES_ASSISTANT_MODE', 'AFTERSALES_DEMO_PASSWORD',
              'AFTERSALES_PORT', 'AFTERSALES_BIND_ADDRESS')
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

    if ($BrowserCheck) {
        $node = (Get-Command node.exe).Source
        $java = (Get-Command java.exe).Source
        $browser = (Resolve-Path -LiteralPath $ChromiumPath).Path
        $env:SPRING_PROFILES_ACTIVE = 'demo'
        $env:AFTERSALES_ASSISTANT_MODE = $BrowserCheck
        $env:AFTERSALES_DEMO_PASSWORD = [guid]::NewGuid().ToString('N')
        $env:AFTERSALES_BIND_ADDRESS = '127.0.0.1'
        $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
        $listener.Start()
        $env:AFTERSALES_PORT = $listener.LocalEndpoint.Port
        $listener.Stop()
        $mavenArgs = @('-B', '-ntp', '-DskipTests', 'package')
    } elseif ($Demo) {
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
        if ($BrowserCheck) {
            [xml]$pom = Get-Content -Raw -LiteralPath 'pom.xml'
            $jar = "target/$($pom.project.artifactId)-$($pom.project.version).jar"
            $webLogs = @{
                RedirectStandardOutput = Join-Path $instance 'web.stdout.log'
                RedirectStandardError = Join-Path $instance 'web.stderr.log'
            }
            $webProcess = Start-Process -FilePath $java -ArgumentList @('-jar', $jar) -WindowStyle Hidden -PassThru @webLogs
            $base = "http://127.0.0.1:$env:AFTERSALES_PORT"
            $deadline = [DateTime]::UtcNow.AddSeconds(45)
            do {
                if ($webProcess.HasExited) {
                    throw "The demo app exited during startup (code $($webProcess.ExitCode))."
                }
                try {
                    $ready = (Invoke-WebRequest -Uri "$base/login" -TimeoutSec 2).StatusCode -eq 200
                } catch {
                    $ready = $false
                }
                if (-not $ready) {
                    Start-Sleep -Milliseconds 250
                }
            } until ($ready -or [DateTime]::UtcNow -ge $deadline)
            if (-not $ready) {
                throw 'The demo app did not start within 45 seconds.'
            }
            $mysql = Join-Path $MySqlBin 'mysql.exe'
            $clientOptions = Join-Path $instance 'client.cnf'
            @"
[client]
host=127.0.0.1
port=$port
user=aftersales_test
password=$dbPassword
database=aftersales_test
"@ | Set-Content -LiteralPath $clientOptions -Encoding ascii
            $mysqlArgs = @("--defaults-file=$clientOptions", '--batch', '--skip-column-names', '--get-server-public-key')
            $emptyCount = & $mysql @mysqlArgs -e 'SELECT COUNT(*) FROM aftersales_ticket'
            if ($LASTEXITCODE -ne 0 -or $emptyCount -ne '0') {
                throw 'Fresh MySQL ticket count is not zero.'
            }
            & $node 'scripts/Test-Browser.mjs' $base $browser (Join-Path $instance 'browser')
            if ($LASTEXITCODE -ne 0) {
                throw "Browser acceptance failed (mode $BrowserCheck, exit $LASTEXITCODE)."
            }
            $counts = & $mysql @mysqlArgs -e 'SELECT (SELECT COUNT(*) FROM aftersales_ticket), (SELECT COUNT(*) FROM aftersales_ticket WHERE order_id=1001 AND item_id=101 AND missing_quantity=1 AND draft_id IS NOT NULL), (SELECT COUNT(*) FROM ticket_history)'
            if ($LASTEXITCODE -ne 0 -or (($counts -split [char]9) -join ',') -cne '1,1,1') {
                throw 'Final MySQL ticket, linked draft, or history count does not match.'
            }
            [ordered]@{ mode = $BrowserCheck; mysqlBefore = 0; mysqlAfterReplay = 1; linkedDraft = 1; history = 1 } |
                ConvertTo-Json -Compress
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
    if ($webProcess -and -not $webProcess.HasExited) {
        Stop-Process -InputObject $webProcess -Force
        $webProcess.WaitForExit()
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
