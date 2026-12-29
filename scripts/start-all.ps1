# EventFlow - Start All Microservices (Local Development)
$ErrorActionPreference = "Stop"

$env:JAVA_HOME = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { $env:JAVA_HOME } else { "C:\tools\jdk-21" }
$env:MAVEN_HOME = if ($env:MAVEN_HOME -and (Test-Path "$env:MAVEN_HOME\bin\mvn.cmd")) { $env:MAVEN_HOME } else { "C:\tools\apache-maven-3.9.9" }
$env:Path = "$env:JAVA_HOME\bin;$env:MAVEN_HOME\bin;$env:Path"

$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

Write-Host "Ensuring Docker infrastructure (LocalStack + PostgreSQL 15) is healthy..." -ForegroundColor Cyan
docker compose up -d --wait

$services = @(
    @{ Name = "order-service";        Port = 8081 },
    @{ Name = "inventory-service";    Port = 8082 },
    @{ Name = "payment-service";      Port = 8083 },
    @{ Name = "notification-service"; Port = 8084 }
)

foreach ($svc in $services) {
    $dir = Join-Path $root "services\$($svc.Name)"
    Write-Host "Starting $($svc.Name) on port $($svc.Port)..." -ForegroundColor Yellow
    Start-Process powershell -ArgumentList "-NoExit", "-Command", `
        "`$env:JAVA_HOME='$env:JAVA_HOME'; `$env:MAVEN_HOME='$env:MAVEN_HOME'; `$env:Path='$env:JAVA_HOME\bin;$env:MAVEN_HOME\bin;' + `$env:Path; Set-Location '$dir'; mvn spring-boot:run"
}

Write-Host "`nAll 4 microservices launched in separate windows." -ForegroundColor Green
Write-Host "Start frontend with: cd d:\projects\EventFlow\frontend; npm.cmd run dev" -ForegroundColor Cyan
