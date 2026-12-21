# Kiểm thử Hiệu năng & Đồng thời (k6 Performance Suite)

Thư mục này chứa bộ kịch bản **k6** kiểm thử chịu tải (Load Test), ranh giới phân quyền dưới tải cao, và bắn đồng thời (Race Condition Burst) trực tiếp qua `api-gateway` (`http://localhost:8080`).

## 1. Cài đặt k6 trên Windows
Mở PowerShell và chạy:
```powershell
winget install GrafanaLabs.k6
```
*(Sau khi cài xong, mở lại cửa sổ PowerShell mới để nhận lệnh `k6`).*

## 2. Đảm bảo các service đang chạy
Khởi động PostgreSQL trên máy ảo VMware (`10.253.1.147:5432`) cùng các service Backend (`api-gateway`, `auth-service`, `customer-service`, `core-ledger-service`, `saving-service`, `audit-service`).

## 3. Các kịch bản chạy kiểm thử

### A. Smoke Test nhanh (25 giây — 8 VUs)
Kiểm tra nhanh toàn bộ luồng đọc, mở sổ Saga, replay `Idempotency-Key`, chặn RBAC `403`, và đối soát sổ cái (`Reconciliation`) trước/sau tải:
```powershell
k6 run -e PROFILE=smoke perf/k6-banking-load-test.js
```

### B. Load Test chịu tải chuẩn (2 phút 15 giây — tăng dần lên 60 VUs)
Đo thông lượng (`http_reqs`), độ trễ `p(95)` cho tác vụ đọc (`< 300ms`) và tác vụ ghi (`< 800ms`), tỷ lệ lỗi `5xx < 1%`:
```powershell
k6 run --summary-export=perf/load-summary.json perf/k6-banking-load-test.js
```

### C. Race Condition & Concurrent Idempotency Burst (20 VUs bắn song song cùng thời điểm)
Bắn đồng thời 20 luồng với cùng một `Idempotency-Key` để chứng minh khóa `pg_advisory_xact_lock` chỉ trừ tiền **đúng 1 lần (20.000 VND)** và đối soát sổ cái giữ cân bằng tuyệt đối:
```powershell
k6 run perf/k6-race-double-spend.js
```
