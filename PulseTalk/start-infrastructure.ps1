param(
    [switch]$IncludeCanal = $true
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$RootDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $RootDir

Write-Host "[1/4] 检查 .env.local 环境配置文件..." -ForegroundColor Cyan
$envFile = Join-Path $RootDir ".env.local"
if (-not (Test-Path $envFile)) {
    $exampleFile = Join-Path $RootDir ".env.local.example"
    if (Test-Path $exampleFile) {
        Copy-Item $exampleFile $envFile
        Write-Host "已从 .env.local.example 复制生成 .env.local，请确认密码和 API Key 配置。" -ForegroundColor Yellow
    } else {
        throw "未找到 .env.local 或 .env.local.example"
    }
}

Get-Content $envFile -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if ($line -and -not $line.StartsWith("#")) {
        $idx = $line.IndexOf("=")
        if ($idx -gt 0) {
            $k = $line.Substring(0, $idx).Trim()
            $v = $line.Substring($idx + 1).Trim()
            if ($k -notin @("DASHSCOPE_API_KEY", "QWEN_API_KEY", "PULSETALK_MODEL_MASTER_KEY")) {
                [Environment]::SetEnvironmentVariable($k, $v, "Process")
            }
        }
    }
}

function Get-EnvInt([string]$Name, [int]$Default) {
    $v = [Environment]::GetEnvironmentVariable($Name, "Process")
    if ($v -and ($v -as [int])) { return [int]$v }
    return $Default
}

function Test-DockerReady {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $null = cmd /c "docker info >nul 2>&1"
        return ($LASTEXITCODE -eq 0)
    } finally {
        $ErrorActionPreference = $prev
    }
}

function New-HmacSha256([byte[]]$Key, [string]$Data) {
    $hmac = New-Object System.Security.Cryptography.HMACSHA256
    $hmac.Key = $Key
    try {
        return $hmac.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($Data))
    } finally {
        $hmac.Dispose()
    }
}

function Get-Sha256Hex([string]$Data) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        $bytes = $sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($Data))
        return ([System.BitConverter]::ToString($bytes) -replace "-", "").ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

function Ensure-MinioBucket([string]$Endpoint, [string]$AccessKey, [string]$SecretKey, [string]$Bucket) {
    $uri = [Uri]$Endpoint
    $hostHeader = $uri.Authority
    $now = [DateTime]::UtcNow
    $amzDate = $now.ToString("yyyyMMddTHHmmssZ")
    $dateStamp = $now.ToString("yyyyMMdd")
    $region = "us-east-1"
    $service = "s3"
    $payloadHash = Get-Sha256Hex ""
    $canonicalUri = "/$Bucket"
    $canonicalHeaders = "host:$hostHeader`nx-amz-content-sha256:$payloadHash`nx-amz-date:$amzDate`n"
    $signedHeaders = "host;x-amz-content-sha256;x-amz-date"
    $canonicalRequest = "PUT`n$canonicalUri`n`n$canonicalHeaders`n$signedHeaders`n$payloadHash"
    $credentialScope = "$dateStamp/$region/$service/aws4_request"
    $stringToSign = "AWS4-HMAC-SHA256`n$amzDate`n$credentialScope`n$(Get-Sha256Hex $canonicalRequest)"

    $kDate = New-HmacSha256 ([System.Text.Encoding]::UTF8.GetBytes("AWS4$SecretKey")) $dateStamp
    $kRegion = New-HmacSha256 $kDate $region
    $kService = New-HmacSha256 $kRegion $service
    $kSigning = New-HmacSha256 $kService "aws4_request"
    $sigBytes = New-HmacSha256 $kSigning $stringToSign
    $signature = ([System.BitConverter]::ToString($sigBytes) -replace "-", "").ToLowerInvariant()

    $auth = "AWS4-HMAC-SHA256 Credential=$AccessKey/$credentialScope, SignedHeaders=$signedHeaders, Signature=$signature"
    $headers = @{
        "x-amz-date"           = $amzDate
        "x-amz-content-sha256" = $payloadHash
        "Authorization"        = $auth
    }
    try {
        Invoke-WebRequest -Method Put -Uri "$($Endpoint.TrimEnd('/'))/$Bucket" -Headers $headers -UseBasicParsing -TimeoutSec 10 | Out-Null
        Write-Host "  [OK] MinIO Bucket '$Bucket' 已创建" -ForegroundColor Green
    } catch {
        $resp = $_.Exception.Response
        if ($resp -and ([int]$resp.StatusCode -eq 409)) {
            Write-Host "  [OK] MinIO Bucket '$Bucket' 已存在" -ForegroundColor Green
        } else {
            Write-Host "  [WARN] 创建 MinIO Bucket '$Bucket' 失败: $($_.Exception.Message)" -ForegroundColor Yellow
        }
    }
}

Write-Host "[2/4] 检查 Docker 引擎状态..." -ForegroundColor Cyan
$dockerCmd = Get-Command docker -ErrorAction SilentlyContinue
if (-not $dockerCmd) {
    throw "未检测到 docker 命令，请先安装并启动 Docker Desktop。"
}

if (-not (Test-DockerReady)) {
    $desktopExe = "C:\Program Files\Docker\Docker\Docker Desktop.exe"
    if (Test-Path $desktopExe) {
        Write-Host "Docker Desktop 未就绪，正在尝试启动并等待..." -ForegroundColor Yellow
        $prev = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        $null = cmd /c "docker desktop start >nul 2>&1"
        if ($LASTEXITCODE -ne 0) {
            Start-Process -FilePath $desktopExe | Out-Null
        }
        $ErrorActionPreference = $prev
        $deadline = (Get-Date).AddSeconds(90)
        $ready = $false
        while ((Get-Date) -lt $deadline) {
            Start-Sleep -Seconds 3
            if (Test-DockerReady) {
                $ready = $true
                break
            }
        }
        if (-not $ready) {
            throw "Docker Desktop 启动超时（90秒内未就绪）。请手动打开 Docker Desktop 并确认其处于 Running 状态后重试。"
        }
    } else {
        throw "Docker 守护进程未运行，请手动启动 Docker Desktop 后重试。"
    }
}

Write-Host "[3/4] 启动 docker-compose-local.yml 中间件栈..." -ForegroundColor Cyan
$services = @("mysql", "redis", "nacos", "kafka", "pgvector", "minio")
if ($IncludeCanal -and $env:CANAL_ENABLED -ne "false") {
    $services += "canal"
}

$prev = $ErrorActionPreference
$ErrorActionPreference = "Continue"
& docker compose --env-file $envFile -f (Join-Path $RootDir "docker-compose-local.yml") up -d @services
$composeExit = $LASTEXITCODE
$ErrorActionPreference = $prev
if ($composeExit -ne 0) {
    throw "docker compose up 失败，请检查镜像拉取或端口占用情况。"
}

Write-Host "[4/4] 等待关键端口与健康检查就绪..." -ForegroundColor Cyan
$mysqlPort = Get-EnvInt "MYSQL_PORT" 3307
$redisPort = Get-EnvInt "REDIS_PORT" 16379
$kafkaPort = Get-EnvInt "KAFKA_PORT" 19092
$pgPort    = Get-EnvInt "PGVECTOR_PORT" 54328
$minioPort = Get-EnvInt "MINIO_API_PORT" 19000
$canalPort = Get-EnvInt "CANAL_PORT" 11112

$checks = @(
    @{ Name = "MySQL";    Host = "127.0.0.1"; Port = $mysqlPort },
    @{ Name = "Redis";    Host = "127.0.0.1"; Port = $redisPort },
    @{ Name = "Nacos";    Host = "127.0.0.1"; Port = 8848 },
    @{ Name = "Kafka";    Host = "127.0.0.1"; Port = $kafkaPort },
    @{ Name = "pgvector"; Host = "127.0.0.1"; Port = $pgPort },
    @{ Name = "MinIO";    Host = "127.0.0.1"; Port = $minioPort }
)
if ($IncludeCanal -and $env:CANAL_ENABLED -ne "false") {
    $checks += @{ Name = "Canal"; Host = "127.0.0.1"; Port = $canalPort }
}

foreach ($c in $checks) {
    $deadline = (Get-Date).AddSeconds(90)
    $ok = $false
    while ((Get-Date) -lt $deadline) {
        $client = New-Object System.Net.Sockets.TcpClient
        try {
            $ar = $client.BeginConnect($c.Host, $c.Port, $null, $null)
            if ($ar.AsyncWaitHandle.WaitOne(1000, $false) -and $client.Connected) {
                $ok = $true
                break
            }
        } catch {
        } finally {
            $client.Close()
        }
        Start-Sleep -Seconds 2
    }
    if ($ok) {
        Write-Host "  [OK] $($c.Name) ($($c.Host):$($c.Port)) 已就绪" -ForegroundColor Green
    } else {
        Write-Host "  [WARN] $($c.Name) ($($c.Host):$($c.Port)) 等待超时，请执行 docker compose -f docker-compose-local.yml logs $($c.Name.ToLower()) 排查" -ForegroundColor Yellow
    }
}

# Docker runs /docker-entrypoint-initdb.d only for an empty data volume.
# Apply the same additive migration on upgrades, without resetting an existing volume.
Write-Host "检查消息表和全文索引..." -ForegroundColor Cyan
$migration = Join-Path $RootDir "docker/mysql/init/02-messaging.sql"
$previousEncoding = $OutputEncoding
try {
    $OutputEncoding = [System.Text.UTF8Encoding]::new($false)
    Get-Content -LiteralPath $migration -Encoding UTF8 -Raw |
        docker exec -i pulsetalk-mysql sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --default-character-set=utf8mb4' |
        Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "消息表升级未完成。请先检查 MySQL 状态，修复后可重新运行本脚本。"
    }
} finally {
    $OutputEncoding = $previousEncoding
}

# MinIO Bucket 初始化
$minioUrl = if ($env:MINIO_URL) { $env:MINIO_URL } else { "http://127.0.0.1:$minioPort" }
$minioAk  = if ($env:MINIO_ACCESS_KEY) { $env:MINIO_ACCESS_KEY } else { "minioadmin" }
$minioSk  = if ($env:MINIO_SECRET_KEY) { $env:MINIO_SECRET_KEY } else { "minioadmin123" }
Ensure-MinioBucket -Endpoint $minioUrl -AccessKey $minioAk -SecretKey $minioSk -Bucket "pulsetalk"

Write-Host "`nNacos 就绪检查..." -ForegroundColor Cyan
$nacosDeadline = (Get-Date).AddSeconds(60)
$nacosOk = $false
while ((Get-Date) -lt $nacosDeadline) {
    try {
        $resp = Invoke-WebRequest -Uri "http://127.0.0.1:8848/nacos/v1/console/health/readiness" -UseBasicParsing -TimeoutSec 3
        if ($resp.StatusCode -eq 200) {
            $nacosOk = $true
            break
        }
    } catch {
    }
    Start-Sleep -Seconds 2
}
if ($nacosOk) {
    Write-Host "  [OK] Nacos HTTP API 就绪: http://127.0.0.1:8848/nacos" -ForegroundColor Green
} else {
    Write-Host "  [WARN] Nacos Readiness 暂未返回 200，请稍候片刻再启动微服务。" -ForegroundColor Yellow
}
