$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    docker compose up -d --wait mysql redis
    if ($LASTEXITCODE) { throw 'MySQL or Redis did not start' }
    if ($env:MYSQL_PORT -or $env:MYSQL_DATABASE -or $env:MYSQL_APP_PASSWORD -or (Test-Path .env)) {
        Write-Host 'Maven uses DB_URL, DB_USERNAME, DB_PASSWORD and REDIS_PORT from this terminal for tests.'
    }
    Push-Location frontend
    try {
        if (-not (Test-Path node_modules)) {
            npm ci
            if ($LASTEXITCODE) { throw 'npm ci failed' }
        }
        npm run build
        if ($LASTEXITCODE) { throw 'Frontend build failed' }
    } finally { Pop-Location }
    Push-Location backend
    try {
        mvn -B clean verify
        if ($LASTEXITCODE) { throw 'Backend verification failed' }
    } finally { Pop-Location }
    docker compose up -d --build --wait
    if ($LASTEXITCODE) { throw 'Compose failed' }
    docker compose ps
} finally { Pop-Location }
