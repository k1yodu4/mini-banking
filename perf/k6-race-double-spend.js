import http from "k6/http";
import { check } from "k6";

/**
 * Mini-Banking Parallel Race Condition & Concurrent Idempotency Burst Test (k6)
 *
 * Bắn đồng thời 20 Virtual Users cùng một thời điểm với CÙNG 1 Idempotency-Key
 * để kiểm chứng khóa pg_advisory_xact_lock không bị Double-Spend và đối soát sổ cái cân bằng 100%.
 *
 * Cách chạy:
 *   k6 run perf/k6-race-double-spend.js
 */

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";

export const options = {
  scenarios: {
    parallel_idempotency_burst: {
      executor: "per-vu-iterations",
      vus: 20,
      iterations: 1,
      maxDuration: "30s",
    },
  },
  thresholds: {
    checks: ["rate==1.0"],
  },
};

export function setup() {
  const loginCust = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ username: "customer1", password: "Customer@123" }),
    { headers: { "Content-Type": "application/json" } }
  );
  const loginAdmin = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ username: "admin", password: "Admin@123" }),
    { headers: { "Content-Type": "application/json" } }
  );

  const custToken = loginCust.json().data.accessToken;
  const adminToken = loginAdmin.json().data.accessToken;

  const accs = http
    .get(`${BASE_URL}/api/v1/accounts`, {
      headers: { Authorization: `Bearer ${custToken}` },
    })
    .json().data;
  const payAcc = accs.find((a) => a.accountType === "PAYMENT" && a.status === "ACTIVE");

  // Ensure at least 100,000 VND exists before burst test
  if (payAcc && Number(payAcc.balance) < 100000) {
    http.post(
      `${BASE_URL}/api/v1/accounts/${payAcc.id}/initial-deposit`,
      JSON.stringify({ amount: 500000, description: "Top-up for k6 race test" }),
      {
        headers: {
          Authorization: `Bearer ${adminToken}`,
          "Content-Type": "application/json",
          "Idempotency-Key": `k6-topup-${Date.now()}`,
        },
      }
    );
  }

  const updatedAcc = http
    .get(`${BASE_URL}/api/v1/accounts/${payAcc.id}`, {
      headers: { Authorization: `Bearer ${custToken}` },
    })
    .json().data;

  return {
    custToken,
    adminToken,
    paymentAccountId: payAcc.id,
    balanceBefore: Number(updatedAcc.balance),
    sharedIdempotencyKey: `RACE-SHARED-KEY-${Date.now()}`,
  };
}

export default function (ctx) {
  const res = http.post(
    `${BASE_URL}/api/v1/savings`,
    JSON.stringify({
      sourcePaymentAccountId: ctx.paymentAccountId,
      productId: 1,
      principalAmount: 20000,
    }),
    {
      headers: {
        Authorization: `Bearer ${ctx.custToken}`,
        "Content-Type": "application/json",
        "Idempotency-Key": ctx.sharedIdempotencyKey,
      },
    }
  );

  check(res, {
    "burst request returned 200 without 500 race crash": (r) => r.status === 200,
  });
}

export function teardown(ctx) {
  const afterAcc = http
    .get(`${BASE_URL}/api/v1/accounts/${ctx.paymentAccountId}`, {
      headers: { Authorization: `Bearer ${ctx.custToken}` },
    })
    .json().data;

  const expectedBalance = ctx.balanceBefore - 20000;
  check(afterAcc, {
    "balance debited STRICTLY ONCE (20,000 VND) across 20 concurrent VUs": (a) =>
      Math.abs(Number(a.balance) - expectedBalance) < 0.01,
  });

  const recon = http.get(`${BASE_URL}/api/v1/reconciliation`, {
    headers: { Authorization: `Bearer ${ctx.adminToken}` },
  });
  check(recon, {
    "post-burst ledger reconciliation healthy": (r) =>
      r.status === 200 && r.json()?.data?.healthy === true,
  });
}
