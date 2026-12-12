param(
    [ValidateSet("All", "UserService", "AiService", "OfflineDataService", "RealTimeService", "RedPacketService", "GateWay")]
    [string]$Service = "All",
    [switch]$IncludeInfra = $false
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$RootDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $RootDir

$PidFile = Join-Path $RootDir ".local-pids.json"
if (-not (Test-Path $PidFile)) {
    Write-Host "未找到 .local-pids.json，没有需要停止的受管微服务进程。" -ForegroundColor Yellow
} else {
    $raw = Get-Content $PidFile -Raw -Encoding UTF8
    $pidObj = if ($raw) { $raw | ConvertFrom-Json } else { $null }
    $remaining = @{}

    if ($pidObj) {
        foreach ($prop in $pidObj.PSObject.Properties) {
            $name = $prop.Name
            $procId = [int]$prop.Value

            if ($Service -ne "All" -and $name -ne $Service) {
                $remaining[$name] = $procId
                continue
            }

            $proc = Get-Process -Id $procId -ErrorAction SilentlyContinue
            if (-not $proc) {
                Write-Host "[$name] PID=$procId 已不存在。" -ForegroundColor DarkGray
                continue
            }

            # 安全校验：确认命令行确实包含对应服务的 JAR 名称，防止 PID 重用误杀其他 Java 进程
            $cimProc = Get-CimInstance Win32_Process -Filter "ProcessId = $procId" -ErrorAction SilentlyContinue
            if ($cimProc -and $cimProc.CommandLine -and ($cimProc.CommandLine -match [regex]::Escape($name))) {
                Stop-Process -Id $procId -Force
                Write-Host "[OK] 已停止 $name (PID=$procId)" -ForegroundColor Green
            } else {
                Write-Host "[SKIP] PID=$procId 命令行与 $name 不匹配，拒绝强制结束。" -ForegroundColor Yellow
            }
        }
    }

    if ($remaining.Count -gt 0) {
        $remaining | ConvertTo-Json | Set-Content -Path $PidFile -Encoding UTF8
    } else {
        Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
    }
}

if ($IncludeInfra) {
    Write-Host "`n正在停止 Docker Compose 中间件栈..." -ForegroundColor Cyan
    $envFile = Join-Path $RootDir ".env.local"
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    if (Test-Path $envFile) {
        & docker compose --env-file $envFile -f (Join-Path $RootDir "docker-compose-local.yml") stop
    } else {
        & docker compose -f (Join-Path $RootDir "docker-compose-local.yml") stop
    }
    $ErrorActionPreference = $prev
}
