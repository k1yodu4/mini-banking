<#
.SYNOPSIS
    Khoi dong toan bo he thong Mini-Banking (6 Spring Boot services + OCR FastAPI + Next.js Frontend)
    va tu dong canh bao kem log ngay khi co bat ky service nao bi loi/dung dot ngot.
#>

param(
    [switch]$SkipBuild,
    [switch]$SkipFrontend,
    [int]$CheckIntervalSeconds = 5,
    [int]$StartupTimeoutSeconds = 120
)

$ErrorActionPreference = "Stop"
$RootDir = $PSScriptRoot
$ServicesDir = Join-Path $RootDir "services"
$OcrDir = Join-Path $ServicesDir "ocr-service"
$FrontendDir = Join-Path $RootDir "frontend"
$LogDir = Join-Path $RootDir "logs"

New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

# Load environment variables from .env (if present) without overriding pre-set non-empty OS env vars
$EnvFile = Join-Path $RootDir ".env"
if (Test-Path $EnvFile) {
    Write-Host "[ENV]   Dang nap cau hinh bao mat tu file .env..." -ForegroundColor Cyan
    Get-Content $EnvFile | ForEach-Object {
        $line = $_.Trim()
        if ($line -and -not $line.StartsWith("#") -and $line.Contains("=")) {
            $parts = $line.Split("=", 2)
            $key = $parts[0].Trim()
            $val = $parts[1].Trim()
            if (($val.StartsWith('"') -and $val.EndsWith('"')) -or ($val.StartsWith("'") -and $val.EndsWith("'"))) {
                $val = $val.Substring(1, $val.Length - 2)
            }
            if ($key -and $val) {
                [Environment]::SetEnvironmentVariable($key, $val, "Process")
            }
        }
    }
} else {
    Write-Host "[WARN]  Khong tim thay file .env tai $EnvFile (hay copy tu .env.example)!" -ForegroundColor Yellow
}

# Locate Maven
$MvnCmd = "mvn"
if (-not (Get-Command "mvn" -ErrorAction SilentlyContinue)) {
    $FallbackMvn = "C:\Program Files\Apache\Maven\apache-maven-3.10.2\bin\mvn.cmd"
    if (Test-Path $FallbackMvn) {
        $MvnCmd = $FallbackMvn
    } else {
        Write-Host "[ERROR] Khong tim thay Maven (mvn) trong PATH." -ForegroundColor Red
        exit 1
    }
}

# Locate uvicorn (prefer venv inside ocr-service if available)
$UvicornCmd = "uvicorn"
$VenvUvicorn = Join-Path $OcrDir ".venv\Scripts\uvicorn.exe"
$VenvUvicorn2 = Join-Path $OcrDir "venv\Scripts\uvicorn.exe"
if (Test-Path $VenvUvicorn) {
    $UvicornCmd = $VenvUvicorn
} elseif (Test-Path $VenvUvicorn2) {
    $UvicornCmd = $VenvUvicorn2
}

if (-not $SkipBuild) {
    Write-Host "[BUILD] Dang build common-core & 6 Spring Boot microservices..." -ForegroundColor Cyan
    Push-Location $ServicesDir
    try {
        & $MvnCmd install -DskipTests
        if ($LASTEXITCODE -ne 0) {
            Write-Host "[ERROR] Build Maven that bai! Dung khoi dong." -ForegroundColor Red
            exit 1
        }
    } finally {
        Pop-Location
    }
}

$ServiceDefs = @(
    @{ Name = "audit-service";       Port = 8085; Dir = $ServicesDir; File = $MvnCmd;     Args = "-pl audit-service spring-boot:run" },
    @{ Name = "customer-service";    Port = 8082; Dir = $ServicesDir; File = $MvnCmd;     Args = "-pl customer-service spring-boot:run" },
    @{ Name = "core-ledger-service"; Port = 8083; Dir = $ServicesDir; File = $MvnCmd;     Args = "-pl core-ledger-service spring-boot:run" },
    @{ Name = "auth-service";        Port = 8081; Dir = $ServicesDir; File = $MvnCmd;     Args = "-pl auth-service spring-boot:run" },
    @{ Name = "saving-service";      Port = 8084; Dir = $ServicesDir; File = $MvnCmd;     Args = "-pl saving-service spring-boot:run" },
    @{ Name = "api-gateway";         Port = 8080; Dir = $ServicesDir; File = $MvnCmd;     Args = "-pl api-gateway spring-boot:run" },
    @{ Name = "ocr-service";         Port = 8090; Dir = $OcrDir;      File = $UvicornCmd; Args = "main:app --host 0.0.0.0 --port 8090" }
)

if (-not $SkipFrontend) {
    $ServiceDefs += @{ Name = "frontend"; Port = 3000; Dir = $FrontendDir; File = "npm.cmd"; Args = "run dev" }
}

function Test-LocalPort([int]$Port) {
    try {
        $client = New-Object System.Net.Sockets.TcpClient
        $iar = $client.BeginConnect("127.0.0.1", $Port, $null, $null)
        $connected = $iar.AsyncWaitHandle.WaitOne(500, $false)
        if ($connected) {
            $client.EndConnect($iar)
            $client.Close()
            return $true
        }
        $client.Close()
        return $false
    } catch {
        return $false
    }
}

function Show-ServiceLogTail([hashtable]$Svc) {
    foreach ($logPath in @($Svc.ErrLog, $Svc.OutLog)) {
        if ($logPath -and (Test-Path $logPath)) {
            $tail = Get-Content -Path $logPath -Tail 20 -ErrorAction SilentlyContinue
            if ($tail) {
                Write-Host "  --- 20 dong cuoi cua $([System.IO.Path]::GetFileName($logPath)) ---" -ForegroundColor DarkYellow
                $tail | ForEach-Object { Write-Host "  $_" -ForegroundColor DarkGray }
            }
        }
    }
}

$Running = @()

Write-Host ""
Write-Host "==========================================================" -ForegroundColor Cyan
Write-Host "  KHOI DONG TOAN BO HE THONG MINI-BANKING ($($ServiceDefs.Count) SERVICES)" -ForegroundColor Cyan
Write-Host "  Log luu tai: $LogDir" -ForegroundColor DarkGray
Write-Host "==========================================================" -ForegroundColor Cyan

foreach ($def in $ServiceDefs) {
    $outLog = Join-Path $LogDir "$($def.Name).log"
    $errLog = Join-Path $LogDir "$($def.Name).err.log"
    Remove-Item -Path $outLog, $errLog -Force -ErrorAction SilentlyContinue

    try {
        $proc = Start-Process -FilePath $def.File `
                              -ArgumentList $def.Args `
                              -WorkingDirectory $def.Dir `
                              -RedirectStandardOutput $outLog `
                              -RedirectStandardError $errLog `
                              -NoNewWindow `
                              -PassThru

        Write-Host ("[START] {0,-22} | Port {1,-5} | PID {2}" -f $def.Name, $def.Port, $proc.Id) -ForegroundColor Green
        $Running += @{
            Name          = $def.Name
            Port          = $def.Port
            Process       = $proc
            OutLog        = $outLog
            ErrLog        = $errLog
            StartedAt     = Get-Date
            IsUp          = $false
            AlertedCrash  = $false
            AlertedSlow   = $false
        }
    } catch {
        Write-Host ("[ERROR] Khong the khoi dong {0}: {1}" -f $def.Name, $_.Exception.Message) -ForegroundColor Red
    }
}

Write-Host ""
Write-Host "[MONITOR] Dang theo doi trang thai cac service (Nhan Ctrl+C de dung tat ca)..." -ForegroundColor Yellow

try {
    while ($true) {
        Start-Sleep -Seconds $CheckIntervalSeconds

        foreach ($svc in $Running) {
            if ($svc.Process.HasExited) {
                if (-not $svc.AlertedCrash) {
                    $svc.AlertedCrash = $true
                    $time = Get-Date -Format "HH:mm:ss"
                    Write-Host ""
                    Write-Host ("[$time] [CANH BAO LOI] Service '{0}' (Port {1}) da bi dung dot ngot! ExitCode = {2}" -f $svc.Name, $svc.Port, $svc.Process.ExitCode) -ForegroundColor Red
                    Show-ServiceLogTail $svc
                    [Console]::Beep(800, 300)
                }
                continue
            }

            $portOpen = Test-LocalPort -Port $svc.Port
            if ($portOpen -and -not $svc.IsUp) {
                $svc.IsUp = $true
                $time = Get-Date -Format "HH:mm:ss"
                Write-Host ("[$time] [UP]    {0,-22} | Port {1,-5} san sang!" -f $svc.Name, $svc.Port) -ForegroundColor Green
            } elseif (-not $portOpen -and $svc.IsUp) {
                $svc.IsUp = $false
                $time = Get-Date -Format "HH:mm:ss"
                Write-Host ("[$time] [CANH BAO LOI] Service '{0}' (Port {1}) khong con phan hoi tren port!" -f $svc.Name, $svc.Port) -ForegroundColor Red
                Show-ServiceLogTail $svc
            } elseif (-not $portOpen -and -not $svc.IsUp -and -not $svc.AlertedSlow) {
                $elapsed = ((Get-Date) - $svc.StartedAt).TotalSeconds
                if ($elapsed -ge $StartupTimeoutSeconds) {
                    $svc.AlertedSlow = $true
                    $time = Get-Date -Format "HH:mm:ss"
                    Write-Host ("[$time] [TIMEOUT] Service '{0}' (Port {1}) chua mo port sau {2}s. Kiem tra log:" -f $svc.Name, $svc.Port, $StartupTimeoutSeconds) -ForegroundColor Yellow
                    Show-ServiceLogTail $svc
                }
            }
        }
    }
} finally {
    Write-Host ""
    Write-Host "[STOP] Dang dung toan bo cac service..." -ForegroundColor Cyan
    foreach ($svc in $Running) {
        if ($svc.Process -and -not $svc.Process.HasExited) {
            try {
                Stop-Process -Id $svc.Process.Id -Force -ErrorAction SilentlyContinue
                Write-Host ("  - Da dung {0} (PID {1})" -f $svc.Name, $svc.Process.Id) -ForegroundColor DarkGray
            } catch {
                # ignore
            }
        }
    }
    Write-Host "[DONE] Da dung xong tat ca service." -ForegroundColor Cyan
}
