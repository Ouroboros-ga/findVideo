$ErrorActionPreference = "Stop"
Set-Location -Path $PSScriptRoot

$port = if ($env:PORT) { $env:PORT } else { "8000" }
$bindHost = if ($env:HOST) { $env:HOST } else { "0.0.0.0" }

Write-Host "正在启动 拾光 FindVideo (http://127.0.0.1:$port)..." -ForegroundColor Cyan
uv run --python 3.12 uvicorn app.main:app --host $bindHost --port $port
