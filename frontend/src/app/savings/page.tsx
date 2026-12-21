"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import OtpModal from "@/components/OtpModal";
import {
  Account,
  SavingDeposit,
  SavingProduct,
  apiFetch,
  formatVnd,
  newIdempotencyKey,
} from "@/lib/api";

export default function SavingsPage() {
  const [products, setProducts] = useState<SavingProduct[]>([]);
  const [paymentAccounts, setPaymentAccounts] = useState<Account[]>([]);
  const [deposits, setDeposits] = useState<SavingDeposit[]>([]);

  const [sourceAccId, setSourceAccId] = useState<number | "">("");
  const [selectedProductId, setSelectedProductId] = useState<number | "">("");
  const [principal, setPrincipal] = useState("500000");
  const [simulateMaturity, setSimulateMaturity] = useState(true);

  const [earlyWarningDeposit, setEarlyWarningDeposit] = useState<SavingDeposit | null>(null);
  const [settlingDeposit, setSettlingDeposit] = useState<SavingDeposit | null>(null);
  const [loading, setLoading] = useState(false);
  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");

  const loadAll = useCallback(async () => {
    const [prods, accs, deps] = await Promise.all([
      apiFetch<SavingProduct[]>("/api/v1/savings/products"),
      apiFetch<Account[]>("/api/v1/accounts"),
      apiFetch<SavingDeposit[]>("/api/v1/savings"),
    ]);
    setProducts(prods);
    const activePay = accs.filter((a) => a.accountType === "PAYMENT" && a.status === "ACTIVE");
    setPaymentAccounts(activePay);
    setDeposits(deps);
    if (activePay.length > 0 && sourceAccId === "") setSourceAccId(activePay[0].id);
    if (prods.length > 0 && selectedProductId === "") setSelectedProductId(prods[0].id);
  }, [sourceAccId, selectedProductId]);

  useEffect(() => {
    loadAll().catch(() => { });
  }, [loadAll]);

  const chosenProduct = products.find((p) => p.id === Number(selectedProductId));
  const selectedAccount = paymentAccounts.find((a) => a.id === Number(sourceAccId));

  // Issue 6: Identical validation rules on Frontend & Backend with clear Vietnamese reasons!
  function validateAmountClientSide(rawVal: string): string | null {
    const cleaned = rawVal.trim();
    if (!cleaned || Number.isNaN(Number(cleaned))) {
      return "Vui lòng nhập số tiền gửi hợp lệ.";
    }
    const val = Number(cleaned);
    if (val <= 0) {
      return "Số tiền gửi tiết kiệm phải lớn hơn 0 VND.";
    }
    const min = chosenProduct ? Number(chosenProduct.minAmount) || 10000 : 10000;
    const max = chosenProduct ? Number(chosenProduct.maxAmount) || 5000000000 : 5000000000;
    const step = chosenProduct ? Number(chosenProduct.multipleAmount) || 100 : 100;

    if (val < min) {
      return `Số tiền gửi (${formatVnd(val)}) thấp hơn mức tối thiểu quy định là ${formatVnd(min)}.`;
    }
    if (val > max) {
      return `Số tiền gửi (${formatVnd(val)}) vượt quá hạn mức tối đa ${formatVnd(max)}/sổ.`;
    }
    if (step > 0 && Math.round(val) % step !== 0) {
      return `Số tiền gửi (${formatVnd(val)}) phải là bội số của ${formatVnd(step)}.`;
    }
    if (selectedAccount && val > Number(selectedAccount.balance)) {
      return `Số tiền gửi vượt quá số dư khả dụng của tài khoản nguồn (${formatVnd(selectedAccount.balance)}).`;
    }
    return null;
  }

  async function handleOpenSaving(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    setMsg("");

    const validationError = validateAmountClientSide(principal);
    if (validationError) {
      setError(validationError);
      return;
    }

    setLoading(true);
    try {
      const dep = await apiFetch<SavingDeposit>("/api/v1/savings", {
        method: "POST",
        headers: { "Idempotency-Key": newIdempotencyKey() },
        body: JSON.stringify({
          sourcePaymentAccountId: Number(sourceAccId),
          productId: Number(selectedProductId),
          principalAmount: Number(principal),
        }),
      });
      setMsg(
        `Mở sổ tiết kiệm ${dep.depositNumber} (${dep.productName}) thành công! Lãi dự kiến cuối kỳ: ${formatVnd(
          dep.expectedInterest
        )}`
      );
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Mở sổ tiết kiệm thất bại");
    } finally {
      setLoading(false);
    }
  }

  async function executeSettle(stepUpToken: string) {
    if (!settlingDeposit) return;
    const target = settlingDeposit;
    setSettlingDeposit(null);
    setError("");
    setMsg("");
    setLoading(true);
    try {
      const settled = await apiFetch<SavingDeposit>(`/api/v1/savings/${target.id}/settle`, {
        method: "POST",
        headers: {
          "Idempotency-Key": newIdempotencyKey(),
          "X-Step-Up-Token": stepUpToken,
        },
        body: JSON.stringify({
          destinationPaymentAccountId: target.sourcePaymentAccountId,
          simulateMaturity,
        }),
      });
      setMsg(
        `Đã tất toán sổ ${settled.depositNumber}! Gốc + Lãi thực nhận: ${formatVnd(
          settled.totalSettledAmount
        )} (Trong đó lãi hạch toán từ SYSTEM_INTEREST_EXPENSE: ${formatVnd(settled.settledInterest)})`
      );
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Tất toán sổ tiết kiệm thất bại");
    } finally {
      setLoading(false);
    }
  }

  const previewInterest =
    chosenProduct && Number(principal) > 0
      ? Math.round((Number(principal) * Number(chosenProduct.annualInterestRate) * (chosenProduct.termMonths * 30.4)) / 365)
      : 0;

  const minRule = chosenProduct ? Number(chosenProduct.minAmount) || 10000 : 10000;
  const maxRule = chosenProduct ? Number(chosenProduct.maxAmount) || 5000000000 : 5000000000;
  const stepRule = chosenProduct ? Number(chosenProduct.multipleAmount) || 100 : 100;

  return (
    <AppShell>
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Tiết kiệm Có kỳ hạn</h1>
        <p className="mt-1 text-sm text-slate-500">
          Mở sổ tiết kiệm lãi suất cố định & Tất toán gốc + lãi qua tài khoản SYSTEM_INTEREST_EXPENSE (FR-06, FR-11)
        </p>
      </div>

      {msg && (
        <div className="mt-4 rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
          {msg}
        </div>
      )}
      {error && (
        <div className="mt-4 rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">
          {error}
        </div>
      )}

      {/* Open New Savings Deposit */}
      <div className="mt-6 grid grid-cols-1 gap-6 lg:grid-cols-3">
        <form
          noValidate
          onSubmit={handleOpenSaving}
          className="lg:col-span-1 rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4"
        >
          <h2 className="text-base font-bold text-slate-900">Mở Sổ Tiết kiệm mới</h2>

          <div>
            <label className="block text-xs font-semibold uppercase text-slate-500">
              Trích từ TK Thanh toán
            </label>
            <select
              value={sourceAccId}
              onChange={(e) => setSourceAccId(Number(e.target.value))}
              className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm"
            >
              {paymentAccounts.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.accountNumber} ({formatVnd(a.balance)})
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="block text-xs font-semibold uppercase text-slate-500">
              Chọn kỳ hạn & Lãi suất cố định
            </label>
            <div className="mt-1.5 grid grid-cols-2 gap-2">
              {products.map((p) => {
                const active = p.id === Number(selectedProductId);
                return (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => setSelectedProductId(p.id)}
                    className={`rounded-xl border p-3 text-left transition ${active
                        ? "border-blue-600 bg-blue-50 ring-1 ring-blue-600"
                        : "border-slate-200 hover:bg-slate-50"
                      }`}
                  >
                    <div className="text-sm font-bold text-slate-900">{p.termMonths} Tháng</div>
                    <div className="text-xs font-semibold text-emerald-700">
                      {(Number(p.annualInterestRate) * 100).toFixed(2)}%/năm
                    </div>
                  </button>
                );
              })}
            </div>
          </div>

          <div>
            <label className="block text-xs font-semibold uppercase text-slate-500">
              Số tiền gửi gốc (VND)
            </label>
            <input
              type="number"
              step="1"
              value={principal}
              onChange={(e) => setPrincipal(e.target.value)}
              placeholder="Ví dụ: 47500 hoặc 5000000"
              className="mt-1 w-full rounded-xl border border-slate-300 px-3.5 py-2.5 text-base font-bold text-slate-900 focus:border-blue-600 focus:outline-none"
            />
            <div className="mt-2 rounded-lg bg-slate-50 p-2.5 text-[11px] text-slate-600 space-y-0.5 border border-slate-200">
              <div>• Tối thiểu: <strong>{formatVnd(minRule)}</strong></div>
              <div>• Tối đa: <strong>{formatVnd(maxRule)}</strong></div>
              <div>• Bội số cho phép: <strong>{formatVnd(stepRule)}</strong></div>
            </div>
            <div className="mt-2 text-xs text-slate-500">
              Lãi ước tính cuối kỳ:{" "}
              <span className="font-bold text-emerald-700">{formatVnd(previewInterest)}</span>
            </div>
          </div>

          <button
            type="submit"
            disabled={loading || paymentAccounts.length === 0}
            className="w-full rounded-xl bg-blue-600 py-2.5 text-sm font-semibold text-white hover:bg-blue-700 disabled:opacity-50"
          >
            {loading ? "Đang xử lý..." : "Xác nhận Mở Sổ Tiết kiệm"}
          </button>
        </form>

        {/* Deposits List */}
        <div className="lg:col-span-2 rounded-2xl border border-slate-200 bg-white p-6 shadow-xs">
          <div className="flex flex-wrap items-center justify-between gap-2 mb-4">
            <h2 className="text-base font-bold text-slate-900">Danh sách Sổ Tiết kiệm của tôi</h2>
            <label className="flex items-center gap-2 text-xs text-slate-600 bg-slate-100 px-3 py-1.5 rounded-lg">
              <input
                type="checkbox"
                checked={simulateMaturity}
                onChange={(e) => setSimulateMaturity(e.target.checked)}
              />
              <span>Mô phỏng đáo hạn khi tất toán </span>
            </label>
          </div>

          {deposits.length === 0 ? (
            <div className="py-12 text-center text-sm text-slate-500">
              Chưa có sổ tiết kiệm nào.
            </div>
          ) : (
            <div className="space-y-3">
              {deposits.map((dep) => (
                <div
                  key={dep.id}
                  className="rounded-xl border border-slate-200 p-4 flex flex-wrap items-center justify-between gap-4"
                >
                  <div>
                    <div className="flex items-center gap-2">
                      <span className="font-mono text-sm font-bold text-slate-900">
                        {dep.depositNumber}
                      </span>
                      <span
                        className={`rounded-full px-2 py-0.5 text-[11px] font-bold ${dep.status === "ACTIVE"
                            ? "bg-emerald-100 text-emerald-800"
                            : "bg-slate-200 text-slate-700"
                          }`}
                      >
                        {dep.status}
                      </span>
                    </div>
                    <div className="mt-1 text-xs text-slate-600">
                      TK Tiết kiệm: <code className="font-mono">{dep.savingAccountNumber}</code> •{" "}
                      {dep.productName} ({(Number(dep.annualInterestRate) * 100).toFixed(2)}%/năm)
                    </div>
                    <div className="mt-0.5 text-xs text-slate-500">
                      Ngày mở: {dep.startDate} → Đáo hạn: {dep.maturityDate}
                    </div>
                  </div>

                  <div className="text-right">
                    <div className="text-base font-bold text-slate-900">
                      Gốc: {formatVnd(dep.principalAmount)}
                    </div>
                    {dep.status === "ACTIVE" ? (
                      <div className="text-xs text-emerald-700">
                        Lãi cuối kỳ: +{formatVnd(dep.expectedInterest)}
                      </div>
                    ) : (
                      <div className="text-xs text-blue-700 font-semibold">
                        Đã tất toán: {formatVnd(dep.totalSettledAmount)} (Lãi:{" "}
                        {formatVnd(dep.settledInterest)})
                      </div>
                    )}

                    {dep.status === "ACTIVE" && (
                      <button
                        onClick={() => {
                          if (simulateMaturity) {
                            setSettlingDeposit(dep);
                          } else {
                            setEarlyWarningDeposit(dep);
                          }
                        }}
                        className={`mt-2 rounded-lg px-3.5 py-1.5 text-xs font-semibold text-white ${
                          simulateMaturity
                            ? "bg-emerald-600 hover:bg-emerald-700"
                            : "bg-amber-600 hover:bg-amber-700"
                        }`}
                      >
                        {simulateMaturity
                          ? "Tất toán đáo hạn (OTP)"
                          : "Rút trước hạn (OTP)"}
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>

      {/* Early Withdrawal Warning Modal before OTP */}
      {earlyWarningDeposit && (() => {
        const principalNum = Number(earlyWarningDeposit.principalAmount);
        const earlyRateNum = Number(earlyWarningDeposit.earlySettlementRate || 0.005);
        const startMs = new Date(earlyWarningDeposit.startDate).getTime();
        const daysHeld = Math.max(0, Math.floor((Date.now() - startMs) / 86400000));
        const earlyInterest = Math.round((principalNum * earlyRateNum * daysHeld) / 365);
        const totalActual = principalNum + earlyInterest;
        return (
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-xs">
            <div className="w-full max-w-md rounded-2xl border border-amber-300 bg-white p-6 shadow-2xl space-y-4">
              <div className="flex items-center gap-2 text-amber-700">
                <span className="text-xl">⚠️</span>
                <h3 className="text-lg font-bold text-slate-900">
                  Cảnh báo Rút tiết kiệm trước hạn
                </h3>
              </div>
              <div className="rounded-xl bg-amber-50 border border-amber-200 p-4 text-sm text-amber-950 space-y-2">
                <p>
                  Sổ <strong>{earlyWarningDeposit.depositNumber}</strong> chưa đến ngày đáo hạn (
                  {earlyWarningDeposit.maturityDate}). Nếu rút sớm, lãi suất sẽ chỉ còn{" "}
                  <strong className="text-red-600">
                    {(earlyRateNum * 100).toFixed(2)}%/năm
                  </strong>{" "}
                  (thay vì {(Number(earlyWarningDeposit.annualInterestRate) * 100).toFixed(2)}%/năm).
                </p>
                <div className="border-t border-amber-200 pt-2 space-y-1 text-xs">
                  <div className="flex justify-between">
                    <span>Tiền gốc:</span>
                    <strong>{formatVnd(principalNum)}</strong>
                  </div>
                  <div className="flex justify-between">
                    <span>Lãi rút sớm ({daysHeld} ngày thực gửi):</span>
                    <strong>+{formatVnd(earlyInterest)}</strong>
                  </div>
                  <div className="flex justify-between text-sm font-bold text-blue-800 pt-1 border-t border-amber-200">
                    <span>Số tiền thực tế nhận về:</span>
                    <span>{formatVnd(totalActual)}</span>
                  </div>
                </div>
              </div>
              <div className="flex justify-end gap-3">
                <button
                  type="button"
                  onClick={() => setEarlyWarningDeposit(null)}
                  className="rounded-xl border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
                >
                  Hủy bỏ
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const target = earlyWarningDeposit;
                    setEarlyWarningDeposit(null);
                    setSettlingDeposit(target);
                  }}
                  className="rounded-xl bg-amber-600 px-4 py-2 text-sm font-semibold text-white hover:bg-amber-700"
                >
                  Tiếp tục xác thực OTP →
                </button>
              </div>
            </div>
          </div>
        );
      })()}

      <OtpModal
        open={Boolean(settlingDeposit)}
        scope="SAVING_SETTLE"
        title={
          simulateMaturity
            ? `Tất toán đáo hạn sổ ${settlingDeposit?.depositNumber || ""}`
            : `Rút trước hạn sổ ${settlingDeposit?.depositNumber || ""}`
        }
        subtitle={
          simulateMaturity
            ? "Đang bật chế độ Mô phỏng đáo hạn: Bạn sẽ nhận đủ Gốc + Lãi kỳ hạn. Nhập mã OTP 6 số để xác nhận."
            : "Rút tiền trước hạn giữa kỳ: Tiền gốc sẽ được hoàn về Tài khoản Thanh toán kèm lãi suất không kỳ hạn (0.5%/năm theo số ngày thực gửi). Nhập mã OTP 6 số để xác nhận."
        }
        onClose={() => setSettlingDeposit(null)}
        onVerified={executeSettle}
      />
    </AppShell>
  );
}
