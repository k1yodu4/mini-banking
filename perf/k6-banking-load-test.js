import http from "k6/http";
import { check, group, sleep } from "k6";
import { Counter, Rate, Trend } from "k6/metrics";

/**
 * Mini-Banking Mixed Workload Load & Integrity Test (k6)
 *
 * Chạy nhanh (Smoke - 25s):
 *   k6 run -e PROFILE=smoke perf/k6-banking-load-test.js
 *
 * Chạy chịu tải chuẩn (Load - 2m15s, tối đa 60 VUs):
 *   k6 run perf/k6-banking-load-test.js
 */

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const PROFILE = (__ENV.PROFILE || "load").toLowerCase();

const readLatency = new Trend("banking_read_duration", true);
const writeLatency = new Trend("banking_write_duration", true);
const server5xxRate = new Rate("banking_5xx_error_rate");
const rbacBlockedCount = new Counter("banking_rbac_blocked_total");

export const options = {
  stages:
    PROFILE === "smoke"
      ? [
          { duration: "10s", target: 8 },
          { duration: "10s", target: 8 },
          { duration: "5s", target: 0 },
        ]
      : [
          { duration: "20s", target: 20 },
          { duration: "45s", target: 50 },
          { duration: "45s", target: 60 },
          { duration: "25s", target: 0 },
        ],
  thresholds: {
    banking_5xx_error_rate: ["rate<0.01"],
    banking_read_duration: ["p(95)<300"],
    banking_write_duration: ["p(95)<800"],
    checks: ["rate>0.98"],
  },
};

function login(username, password) {
  const res = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ username, password }),
    { headers: { "Content-Type": "application/json" } }
  );
  if (res.status !== 200) {
    throw new Error(`Login failed for ${username}: HTTP ${res.status} - ${res.body}`);
  }
  const parsed = res.json();
  return parsed.data.accessToken;
}

export function setup() {
  const cust1Token = login("customer1", "Customer@123");
  const cust2Token = login("customer2", "Customer@123");
  const adminToken = login("admin", "Admin@123");

  const accRes1 = http.get(`${BASE_URL}/api/v1/accounts`, {
    headers: { Authorization: `Bearer ${cust1Token}` },
  });
  const accRes2 = http.get(`${BASE_URL}/api/v1/accounts`, {
    headers: { Authorization: `Bearer ${cust2Token}` },
  });
  const prodRes = http.get(`${BASE_URL}/api/v1/savings/products`, {
    headers: { Authorization: `Bearer ${cust1Token}` },
  });

  const cust1Payment = (accRes1.json()?.data || []).find(
    (a) => a.accountType === "PAYMENT" && a.status === "ACTIVE"
  );
  const cust2Payment = (accRes2.json()?.data || []).find(
    (a) => a.accountType === "PAYMENT" && a.status === "ACTIVE"
  );
  const products = prodRes.json()?.data || [];

  // Pre-load Reconciliation sanity check
  const reconBefore = http.get(`${BASE_URL}/api/v1/reconciliation`, {
    headers: { Authorization: `Bearer ${adminToken}` },
  });
  check(reconBefore, {
    "pre-load ledger is balanced & healthy": (r) =>
      r.status === 200 && r.json()?.data?.healthy === true,
  });

  return {
    cust1Token,
    cust2Token,
    adminToken,
    cust1PaymentId: cust1Payment ? cust1Payment.id : null,
    cust2AccountNumber: cust2Payment ? cust2Payment.accountNumber : null,
    productId: products.length > 0 ? products[0].id : 1,
  };
}

export default function (ctx) {
  const authHeaders = {
    Authorization: `Bearer ${ctx.cust1Token}`,
    "Content-Type": "application/json",
  };

  const roll = Math.random();

  if (roll < 0.65) {
    // 65%: Core Read Workload (Dashboard, Accounts, Transaction History, Account Lookup)
    group("01_read_accounts_and_history", () => {
      const r1 = http.get(`${BASE_URL}/api/v1/accounts`, { headers: authHeaders });
      readLatency.add(r1.timings.duration);
      server5xxRate.add(r1.status >= 500);
      check(r1, { "GET /accounts 200": (r) => r.status === 200 });

      const r2 = http.get(`${BASE_URL}/api/v1/transactions?page=0&size=10`, {
        headers: authHeaders,
      });
      readLatency.add(r2.timings.duration);
      server5xxRate.add(r2.status >= 500);
      check(r2, { "GET /transactions 200": (r) => r.status === 200 });

      if (ctx.cust2AccountNumber) {
        const r3 = http.get(
          `${BASE_URL}/api/v1/accounts/lookup?accountNumber=${ctx.cust2AccountNumber}`,
          { headers: authHeaders }
        );
        readLatency.add(r3.timings.duration);
        server5xxRate.add(r3.status >= 500);
        check(r3, {
          "lookup returns 200 and masks balance": (r) =>
            r.status === 200 && r.json()?.data?.balance === undefined,
        });
      }
    });
  } else if (roll < 0.90 && ctx.cust1PaymentId) {
    // 25%: Distributed Saga Write + Idempotency Replay Verification
    group("02_open_saving_and_idempotency_replay", () => {
      const idempKey = `k6-open-${__VU}-${__ITER}-${Date.now()}`;
      const payload = JSON.stringify({
        sourcePaymentAccountId: ctx.cust1PaymentId,
        productId: ctx.productId,
        principalAmount: 10000,
      });
      const writeHeaders = Object.assign({}, authHeaders, {
        "Idempotency-Key": idempKey,
      });

      const first = http.post(`${BASE_URL}/api/v1/savings`, payload, {
        headers: writeHeaders,
      });
      writeLatency.add(first.timings.duration);
      server5xxRate.add(first.status >= 500);

      // Either 200 (opened) or 400 INSUFFICIENT_BALANCE when demo balance drains
      check(first, {
        "open saving returns 200 or 400 INSUFFICIENT_BALANCE": (r) =>
          r.status === 200 || r.status === 400,
      });

      if (first.status === 200) {
        const firstDepositNo = first.json()?.data?.depositNumber;
        // Immediate duplicate Idempotency-Key replay must return identical depositNumber without double-debiting!
        const replay = http.post(`${BASE_URL}/api/v1/savings`, payload, {
          headers: writeHeaders,
        });
        writeLatency.add(replay.timings.duration);
        server5xxRate.add(replay.status >= 500);
        check(replay, {
          "idempotent replay returns identical depositNumber": (r) =>
            r.status === 200 && r.json()?.data?.depositNumber === firstDepositNo,
        });
      }
    });
  } else {
    // 10%: Security Boundary Under Load (Ensure ThreadLocal SecurityContext never leaks ADMIN privileges!)
    group("03_security_boundary_under_concurrency", () => {
      const forbiddenRes = http.get(`${BASE_URL}/api/v1/reconciliation`, {
        headers: authHeaders,
        responseCallback: http.expectedStatuses(403),
      });
      server5xxRate.add(forbiddenRes.status >= 500);
      const blocked = check(forbiddenRes, {
        "CUSTOMER calling admin reconciliation is strictly 403": (r) => r.status === 403,
      });
      if (blocked) {
        rbacBlockedCount.add(1);
      }
    });
  }

  sleep(0.2);
}

export function teardown(ctx) {
  // Final Accounting Invariant Check: After all concurrent load, SUM(DEBIT) == SUM(CREDIT) & 0 discrepancies!
  const reconAfter = http.get(`${BASE_URL}/api/v1/reconciliation`, {
    headers: { Authorization: `Bearer ${ctx.adminToken}` },
  });
  check(reconAfter, {
    "POST-LOAD RECONCILIATION HEALTHY & BALANCED": (r) =>
      r.status === 200 &&
      r.json()?.data?.healthy === true &&
      r.json()?.data?.systemBalanced === true &&
      r.json()?.data?.mismatchedAccountsCount === 0,
  });
}
