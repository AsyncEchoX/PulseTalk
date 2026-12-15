# 在本机复跑消息压测

以下步骤会在**独立数据库**中写入十万条合成记录，每轮新建 100 个测试账号。需要 Docker Desktop、Node.js 22+、Java 17 和已升级的本地 MySQL 容器。先按 [README](../README.md) 编译后端、安装前端依赖。测试不调用 AI 或红包接口。

## 一次性准备

从仓库根目录开启 PowerShell。确保 `pulsetalk_v2_check` 是未使用的库名，端口 26381、29092、28101、28102、28104、29101 空闲。建表脚本只从开发库复制表定义，命令中不要加 `--force`。若已有同名库，先确认其用途，不要覆盖。

```powershell
$OutputEncoding = [System.Text.UTF8Encoding]::new($false)
Get-Content -Raw -Encoding UTF8 PulseTalk-Web/tests/benchmark-setup.sql |
  docker exec -i pulsetalk-mysql sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --default-character-set=utf8mb4'
if ($LASTEXITCODE -ne 0) { throw "建库失败，请检查库名和现有表" }

docker run --rm -d --name pt-v2-qa-redis -p 127.0.0.1:26381:6379 redis:7.2-alpine
docker run --rm -d --name pt-v2-qa-kafka -p 127.0.0.1:29092:29092 `
  -e KAFKA_NODE_ID=1 -e KAFKA_PROCESS_ROLES=broker,controller `
  -e KAFKA_LISTENERS=PLAINTEXT://0.0.0.0:29092,CONTROLLER://0.0.0.0:9093 `
  -e KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://127.0.0.1:29092 `
  -e KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER `
  -e KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT `
  -e KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093 `
  -e KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 -e KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0 `
  -e KAFKA_NUM_PARTITIONS=3 -e KAFKA_AUTO_CREATE_TOPICS_ENABLE=true apache/kafka:3.7.1
```

## 启动测试进程

在同一个终端执行。仅加载 MySQL 连接信息，用进程环境变量指定隔离的库、Kafka 和 Redis。不要把测试服务注册进开发环境的 Nacos。

```powershell
Set-Location PulseTalk
Get-Content .env.local -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^(MYSQL_[A-Z_]+)=(.*)$') {
    [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2].Trim(), 'Process')
  }
}
$env:MYSQL_HOST='127.0.0.1'
$env:MYSQL_DATABASE='pulsetalk_v2_check'
$env:REDIS_HOST='127.0.0.1'
$env:REDIS_PORT='26381'
$env:KAFKA_BOOTSTRAP_SERVERS='127.0.0.1:29092'
$env:NETTY_PORT='29101'
$env:CANAL_ENABLED='false'
$ports=@{UserService=28104;RealTimeService=28102;OfflineDataService=28101}
$benchServices = foreach ($name in $ports.Keys) {
  $jar=(Resolve-Path "$name/target/$name-0.0.1-SNAPSHOT.jar").Path
  $options=@('-Dfile.encoding=UTF-8','-Duser.timezone=Asia/Shanghai','-XX:ActiveProcessorCount=4',
    '-Xms64m','-Xmx256m','-jar',"`"$jar`"",'--spring.profiles.active=local',
    '--server.address=127.0.0.1',"--server.port=$($ports[$name])",
    '--spring.cloud.nacos.discovery.enabled=false','--spring.cloud.nacos.config.enabled=false',
    '--spring.data.redis.password=','--spring.cloud.service-registry.auto-registration.enabled=false')
  Start-Process -FilePath java.exe -ArgumentList $options -PassThru -WindowStyle Hidden
}
Set-Location ../PulseTalk-Web
```

## 执行和收尾

等待三个进程启动，先执行 15 秒冒烟测试，再执行 10 分钟测试。脚本使用固定的本地端口。指标定义见[验收记录](messaging-verification.md#本机压测口径)。

```powershell
node tests/benchmark.mjs --smoke
node tests/benchmark.mjs --full
```

测试结束后在同一终端停止本轮进程和临时容器，关闭该终端以清除进程级测试配置。

```powershell
$benchServices | Where-Object { -not $_.HasExited } | Stop-Process
docker stop pt-v2-qa-kafka pt-v2-qa-redis
```

专用库保留供复验。后续复跑可直接启动临时 Redis、Kafka 和三个 Java 进程，无需再次执行建库脚本。每轮使用新的群和账号。
