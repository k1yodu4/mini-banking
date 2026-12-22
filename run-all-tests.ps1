param(
    [switch]$IncludeK6
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $Root

Write-Host "==========================================================" -ForegroundColor Cyan
Write-Host "  MINI-BANKING - CHAY TOAN BO KIEM THU TU DONG" -ForegroundColor Cyan
Write-Host "==========================================================" -ForegroundColor Cyan

# 1. Java Microservices (JUnit 5 + Mockito + Concurrency)
Write-Host "`n[1/3] Dang chay Maven test cho toan bo microservices..." -ForegroundColor Yellow
mvn -f services/pom.xml test
if ($LASTEXITCODE -ne 0) {
    Write-Host "[FAIL] Maven test co loi. Vui long kiem tra log o tren." -ForegroundColor Red
    exit $LASTEXITCODE
}

# Tong hop ket qua tu Surefire XML
$xmlFiles = Get-ChildItem -Path "services" -Recurse -Filter "TEST-*.xml" -ErrorAction SilentlyContinue
$totalTests = 0
$totalFailures = 0
$totalErrors = 0
$totalSkipped = 0

Write-Host "`n--- Tong hop ket qua JUnit ---" -ForegroundColor Green
foreach ($f in $xmlFiles) {
    [xml]$doc = Get-Content $f.FullName
    $ts = $doc.testsuite
    $t = [int]$ts.tests
    $fl = [int]$ts.failures
    $er = [int]$ts.errors
    $sk = [int]$ts.skipped
    $totalTests += $t
    $totalFailures += $fl
    $totalErrors += $er
    $totalSkipped += $sk
    Write-Host ("  - {0}: {1} tests (Fail: {2}, Error: {3}, Skip: {4})" -f $ts.name, $t, $fl, $er, $sk)
}
Write-Host ("  => TONG CONG JAVA: {0} tests | PASS: {1} | FAIL: {2} | ERROR: {3}" -f $totalTests, ($totalTests - $totalFailures - $totalErrors - $totalSkipped), $totalFailures, $totalErrors) -ForegroundColor Cyan

# 2. Python OCR Service (pytest)
Write-Host "`n[2/4] Kiem tra & chay pytest cho ocr-service..." -ForegroundColor Yellow
if (Get-Command pytest -ErrorAction SilentlyContinue) {
    Push-Location "services/ocr-service"
    pytest -v --junitxml=target/surefire-reports/TEST-ocr-service.xml
    $pyExit = $LASTEXITCODE
    Pop-Location
    if ($pyExit -ne 0) {
        Write-Host "[FAIL] pytest cho ocr-service co loi." -ForegroundColor Red
        exit $pyExit
    }
} else {
    Write-Host "  [SKIP] Chua cai pytest. Cai bang: pip install pytest httpx" -ForegroundColor DarkGray
}

# 3. Export Excel (.xlsx) & CSV Test Report
Write-Host "`n[3/4] Xuat bang Bao cao Kiem thu ra Excel (.xlsx) & CSV..." -ForegroundColor Yellow
if (Get-Command python -ErrorAction SilentlyContinue) {
    python scripts/export_test_report.py
    if ($LASTEXITCODE -ne 0) {
        Write-Host "[FAIL] Xuat bao cao Excel that bai." -ForegroundColor Red
        exit $LASTEXITCODE
    }
} else {
    Write-Host "  [SKIP] Khong tim thay Python de xuat bao cao Excel." -ForegroundColor DarkGray
}

# 4. Optional: k6 Performance & Race Condition Smoke Test
Write-Host "`n[4/4] Kiem thu hieu nang k6..." -ForegroundColor Yellow
if ($IncludeK6) {
    if (Get-Command k6 -ErrorAction SilentlyContinue) {
        k6 run -e PROFILE=smoke perf/k6-banking-load-test.js
        if ($LASTEXITCODE -ne 0) {
            Write-Host "[FAIL] k6 smoke test co loi." -ForegroundColor Red
            exit $LASTEXITCODE
        }
        k6 run perf/k6-race-double-spend.js
        if ($LASTEXITCODE -ne 0) {
            Write-Host "[FAIL] k6 race test co loi." -ForegroundColor Red
            exit $LASTEXITCODE
        }
    } else {
        Write-Host "  [SKIP] Chua cai k6. Cai bang: winget install GrafanaLabs.k6" -ForegroundColor DarkGray
    }
} else {
    Write-Host "  [SKIP] Bo qua k6 (them co -IncludeK6 khi cac service dang chay)." -ForegroundColor DarkGray
}

Write-Host "`n==========================================================" -ForegroundColor Green
Write-Host "  HOAN TAT KIEM THU TU DONG!" -ForegroundColor Green
Write-Host "==========================================================" -ForegroundColor Green
