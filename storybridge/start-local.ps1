param(
    [int]$Port = 8080
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if (-not (Test-Path ".env")) {
    Copy-Item ".env.example" ".env"
    Write-Host "已从 .env.example 生成本地 .env"
}

Write-Host "1/3 初始化本地三账号测试数据 (alice / bob / carol)..."
uv run python -m story_bridge.cli seed-local

Write-Host "2/3 启动本地模拟上游 (SillyTavern:18001, MuMu Slot 1-3:18101-18103, new-api:18200)..."
$stubJob = Start-Process -FilePath "uv" -ArgumentList "run", "python", "-m", "story_bridge.local_stubs" -PassThru -NoNewWindow

try {
    Write-Host "3/3 启动 StoryBridge 后端服务: http://127.0.0.1:$Port (OpenAPI: http://127.0.0.1:$Port/docs)"
    Write-Host "    Android 模拟器请使用: http://10.0.2.2:$Port"
    uv run uvicorn story_bridge.main:app --host 0.0.0.0 --port $Port --reload
}
finally {
    if ($stubJob -and -not $stubJob.HasExited) {
        Stop-Process -Id $stubJob.Id -Force -ErrorAction SilentlyContinue
    }
}
