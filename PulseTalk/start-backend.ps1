param(
    [ValidateSet("All", "UserService", "AiService", "OfflineDataService", "RealTimeService", "RedPacketService", "GateWay")]
    [string]$Service = "All",
    [switch]$SkipBuild = $false
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$RootDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $RootDir

# 1. 加载 .env.local
$envFile = Join-Path $RootDir ".env.local"
if (-not (Test-Path $envFile)) {
    throw "未找到 .env.local，请先复制 .env.local.example 为 .env.local 或运行 .\start-infrastructure.ps1"
}
Get-Content $envFile -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if ($line -and -not $line.StartsWith("#")) {
        $idx = $line.IndexOf("=")
        if ($idx -gt 0) {
            $k = $line.Substring(0, $idx).Trim()
            $v = $line.Substring($idx + 1).Trim()
            # Reuse exported credentials even when an old .env.local still has an example value.
            if ($k -notin @("DASHSCOPE_API_KEY", "QWEN_API_KEY", "PULSETALK_MODEL_MASTER_KEY") -or
                [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($k, "Process"))) {
                [Environment]::SetEnvironmentVariable($k, $v, "Process")
            }
        }
    }
}

# 2. 解析 JDK 17 与 Maven
$JavaExe = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    Join-Path $env:JAVA_HOME "bin\java.exe"
} else {
    (Get-Command java -ErrorAction Stop).Source
}
$MvnCmd = if ($env:MAVEN_HOME -and (Test-Path (Join-Path $env:MAVEN_HOME "bin\mvn.cmd"))) {
    Join-Path $env:MAVEN_HOME "bin\mvn.cmd"
} else {
    (Get-Command mvn -ErrorAction Stop).Source
}

Write-Host "使用 Java: $JavaExe" -ForegroundColor Cyan
Write-Host "使用 Maven: $MvnCmd" -ForegroundColor Cyan

# 3. 编译打包
if (-not $SkipBuild) {
    Write-Host "`n正在编译打包项目 (mvn clean package -DskipTests)..." -ForegroundColor Cyan
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    & $MvnCmd clean package -DskipTests
    $mvnExit = $LASTEXITCODE
    $ErrorActionPreference = $prevEap
    if ($mvnExit -ne 0) {
        throw "Maven 编译打包失败！"
    }
}

$gatewayPort = if ($env:GATEWAY_PORT -and ($env:GATEWAY_PORT -as [int])) { [int]$env:GATEWAY_PORT } else { 10011 }
$nettyPort   = if ($env:NETTY_PORT -and ($env:NETTY_PORT -as [int])) { [int]$env:NETTY_PORT } else { 19101 }

# 4. 服务清单（严格按依赖顺序）
$ServiceDefs = @(
    @{ Name = "UserService";        Port = 8104;         ExtraPorts = @();            Jar = "UserService\target\UserService-0.0.1-SNAPSHOT.jar" },
    @{ Name = "AiService";          Port = 8105;         ExtraPorts = @();            Jar = "AiService\target\AiService-0.0.1-SNAPSHOT.jar" },
    @{ Name = "OfflineDataService"; Port = 8101;         ExtraPorts = @();            Jar = "OfflineDataService\target\OfflineDataService-0.0.1-SNAPSHOT.jar" },
    @{ Name = "RealTimeService";    Port = 8102;         ExtraPorts = @($nettyPort);  Jar = "RealTimeService\target\RealTimeService-0.0.1-SNAPSHOT.jar" },
    @{ Name = "RedPacketService";   Port = 8103;         ExtraPorts = @();            Jar = "RedPacketService\target\RedPacketService-0.0.1-SNAPSHOT.jar" },
    @{ Name = "GateWay";            Port = $gatewayPort; ExtraPorts = @();            Jar = "GateWay\target\GateWay-0.0.1-SNAPSHOT.jar" }
)

$TargetServices = if ($Service -eq "All") { $ServiceDefs } else { $ServiceDefs | Where-Object { $_.Name -eq $Service } }

$LogDir = Join-Path $RootDir "logs"
if (-not (Test-Path $LogDir)) { New-Item -ItemType Directory -Path $LogDir | Out-Null }

$PidFile = Join-Path $RootDir ".local-pids.json"
$PidMap = @{}
if (Test-Path $PidFile) {
    try {
        $existing = Get-Content $PidFile -Raw -Encoding UTF8 | ConvertFrom-Json
        if ($existing) {
            $existing.PSObject.Properties | ForEach-Object { $PidMap[$_.Name] = [int]$_.Value }
        }
    } catch {
    }
}

function Test-PortListening([int]$Port) {
    $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    return ($null -ne $conn)
}

foreach ($svc in $TargetServices) {
    $name = $svc.Name
    $jarPath = Join-Path $RootDir $svc.Jar
    if (-not (Test-Path $jarPath)) {
        throw "未找到 JAR 包: $jarPath ，请先不要加 -SkipBuild 运行一次编译。"
    }

    # 如果本脚本之前记录过该服务的进程且仍在运行，提示并跳过或检查端口
    if ($PidMap.ContainsKey($name)) {
        $oldPid = $PidMap[$name]
        $oldProc = Get-Process -Id $oldPid -ErrorAction SilentlyContinue
        if ($oldProc) {
            Write-Host "[$name] 已有受管进程在运行 (PID=$oldPid)，跳过重复启动。" -ForegroundColor Yellow
            continue
        }
    }

    $allPorts = @($svc.Port) + $svc.ExtraPorts
    foreach ($p in $allPorts) {
        if (Test-PortListening $p) {
            throw "[$name] 目标端口 $p 已被其他进程占用，请先释放该端口后再启动。"
        }
    }

    $outLog = Join-Path $LogDir "$name.log"
    $errLog = Join-Path $LogDir "$name.err.log"
    if (Test-Path $outLog) { Remove-Item $outLog -Force }
    if (Test-Path $errLog) { Remove-Item $errLog -Force }

    $argList = @(
        "-Dfile.encoding=UTF-8",
        "-Duser.timezone=Asia/Shanghai",
        "-Xms256m",
        "-Xmx512m",
        "-jar",
        $jarPath,
        "--spring.profiles.active=local"
    )

    Write-Host "`n正在启动 [$name] (端口: $($allPorts -join ', '))..." -ForegroundColor Cyan
    # Only AiService needs the model credentials. Restore this shell even on startup failure.
    $hidden = @{}
    try {
        if ($name -ne "AiService") {
            foreach ($key in @("DASHSCOPE_API_KEY", "QWEN_API_KEY", "PULSETALK_MODEL_MASTER_KEY")) {
                $hidden[$key] = [Environment]::GetEnvironmentVariable($key, "Process")
                [Environment]::SetEnvironmentVariable($key, $null, "Process")
            }
        }
        $proc = Start-Process -FilePath $JavaExe `
            -ArgumentList $argList `
            -WorkingDirectory $RootDir `
            -RedirectStandardOutput $outLog `
            -RedirectStandardError $errLog `
            -WindowStyle Hidden `
            -PassThru
    } finally {
        foreach ($key in $hidden.Keys) {
            [Environment]::SetEnvironmentVariable($key, $hidden[$key], "Process")
        }
    }

    $PidMap[$name] = $proc.Id
    $PidMap | ConvertTo-Json | Set-Content -Path $PidFile -Encoding UTF8

    # 等待端口全部就绪
    $deadline = (Get-Date).AddSeconds(90)
    $started = $false
    while ((Get-Date) -lt $deadline) {
        if ($proc.HasExited) {
            Write-Host "[$name] 进程意外退出 (ExitCode=$($proc.ExitCode))，最后 30 行日志：" -ForegroundColor Red
            if (Test-Path $outLog) { Get-Content $outLog -Tail 30 -Encoding UTF8 }
            if (Test-Path $errLog) { Get-Content $errLog -Tail 20 -Encoding UTF8 }
            throw "[$name] 启动失败"
        }
        $allReady = $true
        foreach ($p in $allPorts) {
            if (-not (Test-PortListening $p)) {
                $allReady = $false
                break
            }
        }
        if ($allReady) {
            $started = $true
            break
        }
        Start-Sleep -Seconds 2
    }

    if ($started) {
        Write-Host "  [OK] $name 启动成功 (PID=$($proc.Id), 端口=$($allPorts -join ', '), 日志=$outLog)" -ForegroundColor Green
    } else {
        Write-Host "  [WARN] $name 在 90 秒内未监听完所有端口，请查看日志: $outLog" -ForegroundColor Yellow
    }
}

$minioConsolePort = if ($env:MINIO_CONSOLE_PORT -and ($env:MINIO_CONSOLE_PORT -as [int])) { [int]$env:MINIO_CONSOLE_PORT } else { 19001 }
Write-Host "`n=== 启动完成 ===" -ForegroundColor Green
Write-Host "网关入口:     http://127.0.0.1:$gatewayPort"
Write-Host "WebSocket:    ws://127.0.0.1:$nettyPort/ws/netty"
Write-Host "Nacos 控制台: http://127.0.0.1:8848/nacos"
Write-Host "MinIO 控制台: http://127.0.0.1:$minioConsolePort"
Write-Host "停止后端脚本: .\stop-backend.ps1"
