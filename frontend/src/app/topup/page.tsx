"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import { apiFetch, getStoredUser } from "@/lib/api";

interface AccountDto {
  id: number;
  accountNumber: string;
  accountName: string;
  accountType: string;
  status: string;
  balance: number;
}

interface TopUpConfig {
  minAmount: number;
  maxAmount: number;
  dailyLimit: number;
  dailyUsed: number;
  dailyRemaining: number;
  expiryMinutes: number;
  bankName: string;
  merchantAccount: string;
  merchantName: string;
}

interface TopUpOrder {
  id: string;
  orderCode: string;
  destinationAccountNumber: string;
  amount: number;
  receivedAmount?: number;
  status: string;
  transferContent: string;
  qrImageUrl: string;
  bankName: string;
  merchantAccount: string;
  merchantName: string;
  paymentReference?: string;
  transactionId?: string;
  failureReason?: string;
  expiresAt: string;
  paidAt?: string;
  createdAt: string;
}

const STATUS_BADGE: Record<string, { label: string; cls: string }> = {
  PENDING_PAYMENT: { label: "Chờ thanh toán", cls: "bg-amber-100 text-amber-800 border-amber-200" },
  SUCCESS: { label: "Thành công", cls: "bg-emerald-100 text-emerald-800 border-emerald-200" },
  EXPIRED: { label: "Hết hạn", cls: "bg-slate-200 text-slate-700 border-slate-300" },
  MANUAL_REVIEW: { label: "Chờ khớp tay", cls: "bg-orange-100 text-orange-800 border-orange-200" },
  LATE_PAYMENT: { label: "Tiền về sau hạn", cls: "bg-purple-100 text-purple-800 border-purple-200" },
  REFUNDED: { label: "Đã hoàn tiền", cls: "bg-blue-100 text-blue-800 border-blue-200" },
};

function fmtVnd(n?: number | null) {
  if (n == null) return "0";
  return new Intl.NumberFormat("vi-VN").format(Math.round(Number(n)));
}

function fmtDate(s?: string | null) {
  if (!s) return "-";
  return new Date(s).toLocaleString("vi-VN");
}

export default function TopUpPage() {
  const [accounts, setAccounts] = useState<AccountDto[]>([]);
  const [config, setConfig] = useState<TopUpConfig | null>(null);
  const [orders, setOrders] = useState<TopUpOrder[]>([]);
  const [selectedAccount, setSelectedAccount] = useState("");
  const [amountInput, setAmountInput] = useState("500000");
  const [emailInput, setEmailInput] = useState("");
  const [activeOrder, setActiveOrder] = useState<TopUpOrder | null>(null);
  const [loading, setLoading] = useState(false);
  const [simLoading, setSimLoading] = useState<string | null>(null);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [nowMs, setNowMs] = useState(Date.now());

  const loadAll = useCallback(async () => {
    try {
      const [accRes, cfgRes, ordRes] = await Promise.all([
        apiFetch<AccountDto[]>("/api/v1/accounts"),
        apiFetch<TopUpConfig>("/api/v1/topups/config"),
        apiFetch<TopUpOrder[]>("/api/v1/topups/my"),
      ]);
      const paymentAccs = (accRes || []).filter(
        (a) => a.accountType === "PAYMENT" && a.status === "ACTIVE"
      );
      setAccounts(paymentAccs);
      if (paymentAccs.length > 0) {
        setSelectedAccount((prev) => prev || paymentAccs[0].accountNumber);
      }
      setConfig(cfgRes);
      setOrders(ordRes || []);
      setActiveOrder((prev) => {
        if (!prev) return null;
        return (ordRes || []).find((o) => o.orderCode === prev.orderCode) || prev;
      });
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể tải dữ liệu nạp tiền");
    }
  }, []);

  useEffect(() => {
    const user = getStoredUser();
    if (user?.email) setEmailInput(user.email);
    loadAll();
  }, [loadAll]);

  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, []);

  // Poll order status when viewing a PENDING_PAYMENT order
  useEffect(() => {
    if (!activeOrder || activeOrder.status !== "PENDING_PAYMENT") return;
    const poll = window.setInterval(async () => {
      try {
        const updated = await apiFetch<TopUpOrder>(`/api/v1/topups/${activeOrder.orderCode}`);
        if (updated.status !== activeOrder.status) {
          setActiveOrder(updated);
          if (updated.status === "SUCCESS") {
            setError("");
            setNotice(`Nạp tiền thành công! Đã cộng ${fmtVnd(updated.amount)} đ vào tài khoản ${updated.destinationAccountNumber}.`);
          } else if (updated.status === "EXPIRED") {
            setNotice("");
            setError(`Nạp tiền thất bại: Lệnh ${updated.orderCode} đã hết hạn.`);
          } else if (updated.status === "MANUAL_REVIEW" || updated.status === "LATE_PAYMENT") {
            setNotice("");
            setError(`Lệnh ${updated.orderCode} cần kiểm tra (${updated.status}). Vui lòng liên hệ Admin nếu đã chuyển tiền.`);
          } else {
            setNotice("");
            setError(`Nạp tiền thất bại (${updated.status}).`);
          }
          loadAll();
        }
      } catch {
        // ignore
      }
    }, 4000);
    return () => window.clearInterval(poll);
  }, [activeOrder, loadAll]);

  async function handleCreateOrder(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    setNotice("");
    const num = Number(amountInput.replace(/[^0-9]/g, ""));
    if (!selectedAccount) {
      setError("Vui lòng chọn tài khoản thanh toán nhận tiền.");
      return;
    }
    if (!num || num <= 0) {
      setError("Vui lòng nhập số tiền hợp lệ.");
      return;
    }

    setLoading(true);
    try {
      const order = await apiFetch<TopUpOrder>("/api/v1/topups", {
        method: "POST",
        body: JSON.stringify({
          accountNumber: selectedAccount,
          amount: num,
          customerEmail: emailInput.trim() || undefined,
        }),
      });
      setActiveOrder(order);
      setNotice(`Đã tạo lệnh nạp ${order.orderCode}. Vui lòng quét QR hoặc chuyển khoản đúng nội dung.`);
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Tạo lệnh nạp thất bại");
    } finally {
      setLoading(false);
    }
  }

  async function handleSimulate(scenario: string) {
    if (!activeOrder) return;
    setError("");
    setNotice("");
    setSimLoading(scenario);
    try {
      const res = await apiFetch<{
        status: string;
        duplicate: boolean;
        message: string;
      }>(`/api/v1/topups/${activeOrder.orderCode}/simulate`, {
        method: "POST",
        body: JSON.stringify({ scenario }),
      });
      setNotice(`[${res.status}${res.duplicate ? " - DUPLICATE" : ""}] ${res.message}`);
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Mô phỏng webhook thất bại");
    } finally {
      setSimLoading(null);
    }
  }

  function copyText(text: string, label: string) {
    navigator.clipboard.writeText(text);
    setNotice(`Đã sao chép ${label}: ${text}`);
  }

  const remainingSeconds = activeOrder
    ? Math.max(0, Math.floor((new Date(activeOrder.expiresAt).getTime() - nowMs) / 1000))
    : 0;
  const mm = String(Math.floor(remainingSeconds / 60)).padStart(2, "0");
  const ss = String(remainingSeconds % 60).padStart(2, "0");

  return (
    <AppShell>
      <div className="mx-auto max-w-6xl space-y-6">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-2xl font-bold tracking-tight text-slate-900">Nạp tiền vào tài khoản web</h1>
            <p className="text-sm text-slate-500">
              Tạo lệnh nạp QR (VietQR), xác nhận qua Webhook HMAC-SHA256 và cộng ví nguyên tử (Atomic Double-Entry).
            </p>
          </div>
          {config && (
            <div className="rounded-xl border border-slate-200 bg-white px-4 py-2.5 text-xs text-slate-600 shadow-sm">
              <div>
                Hạn mức ngày: <strong className="text-slate-900">{fmtVnd(config.dailyLimit)} đ</strong>
              </div>
              <div>
                Đã dùng hôm nay: <strong className="text-blue-600">{fmtVnd(config.dailyUsed)} đ</strong> • Còn lại:{" "}
                <strong className="text-emerald-600">{fmtVnd(config.dailyRemaining)} đ</strong>
              </div>
            </div>
          )}
        </div>

        {error && (
          <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>
        )}
        {notice && (
          <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
            {notice}
          </div>
        )}

        <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
          {/* Left: Create Order Form */}
          <form
            onSubmit={handleCreateOrder}
            className="lg:col-span-5 space-y-4 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm"
          >
            <h2 className="text-base font-bold text-slate-900">1. Tạo lệnh nạp tiền</h2>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Tài khoản thanh toán nhận tiền</label>
              <select
                value={selectedAccount}
                onChange={(e) => setSelectedAccount(e.target.value)}
                className="w-full rounded-xl border border-slate-300 px-3.5 py-2.5 text-sm outline-none focus:border-blue-500"
              >
                {accounts.length === 0 && <option value="">Chưa có tài khoản hoạt động</option>}
                {accounts.map((acc) => (
                  <option key={acc.id} value={acc.accountNumber}>
                    {acc.accountNumber} — {acc.accountName} (Số dư: {fmtVnd(acc.balance)} đ)
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Số tiền nạp (VND)</label>
              <input
                type="number"
                min={config?.minAmount ?? 10000}
                max={config?.maxAmount ?? 50000000}
                step="1000"
                value={amountInput}
                onChange={(e) => setAmountInput(e.target.value)}
                className="w-full rounded-xl border border-slate-300 px-3.5 py-2.5 text-base font-semibold outline-none focus:border-blue-500"
                placeholder="Nhập số tiền..."
              />
              {config && (
                <p className="mt-1 text-xs text-slate-500">
                  Tối thiểu: {fmtVnd(config.minAmount)} đ • Tối đa: {fmtVnd(config.maxAmount)} đ/lệnh
                </p>
              )}
              <div className="mt-2 flex flex-wrap gap-1.5">
                {[100000, 500000, 1000000, 5000000, 10000000].map((v) => (
                  <button
                    key={v}
                    type="button"
                    onClick={() => setAmountInput(String(v))}
                    className="rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-xs font-medium text-slate-700 hover:border-blue-400 hover:text-blue-700"
                  >
                    {fmtVnd(v)} đ
                  </button>
                ))}
              </div>
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Gmail nhận thông báo</label>
              <input
                type="email"
                value={emailInput}
                onChange={(e) => setEmailInput(e.target.value)}
                className="w-full rounded-xl border border-slate-300 px-3.5 py-2 text-sm outline-none focus:border-blue-500"
                placeholder="example@gmail.com"
              />
            </div>

            <button
              type="submit"
              disabled={loading || accounts.length === 0}
              className="w-full rounded-xl bg-blue-600 py-3 text-sm font-bold text-white shadow hover:bg-blue-700 disabled:opacity-50"
            >
              {loading ? "Đang tạo lệnh nạp..." : "Tạo mã QR nạp tiền"}
            </button>
          </form>

          {/* Right: Active QR Payment Card */}
          <div className="lg:col-span-7 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-base font-bold text-slate-900">2. Quét mã QR & Thanh toán</h2>
              {activeOrder && (
                <span
                  className={`rounded-full border px-3 py-1 text-xs font-bold ${
                    STATUS_BADGE[activeOrder.status]?.cls || "bg-slate-100 text-slate-700"
                  }`}
                >
                  {STATUS_BADGE[activeOrder.status]?.label || activeOrder.status}
                </span>
              )}
            </div>

            {!activeOrder ? (
              <div className="flex h-64 flex-col items-center justify-center rounded-xl border-2 border-dashed border-slate-200 text-center text-sm text-slate-400">
                <div className="text-3xl mb-2">📱</div>
                Nhập số tiền và bấm <strong>Tạo mã QR nạp tiền</strong> để lấy mã lệnh và thông tin chuyển khoản.
              </div>
            ) : (
              <div className="space-y-4">
                <div className="grid grid-cols-1 gap-5 sm:grid-cols-2">
                  <div className="flex flex-col items-center rounded-xl border border-slate-200 bg-slate-50 p-4">
                    <img
                      src={activeOrder.qrImageUrl}
                      alt={`VietQR ${activeOrder.orderCode}`}
                      className="h-52 w-52 rounded-lg bg-white object-contain p-1 shadow-sm"
                    />
                    {activeOrder.status === "PENDING_PAYMENT" && (
                      <div className="mt-2 text-xs font-semibold text-amber-700">
                        Hết hạn sau: <span className="font-mono text-sm">{mm}:{ss}</span>
                      </div>
                    )}
                  </div>

                  <div className="space-y-2.5 text-sm">
                    <div className="rounded-lg bg-slate-50 p-2.5">
                      <div className="text-[11px] text-slate-500">Ngân hàng</div>
                      <div className="font-semibold text-slate-900">{activeOrder.bankName}</div>
                    </div>
                    <div className="flex items-center justify-between rounded-lg bg-slate-50 p-2.5">
                      <div>
                        <div className="text-[11px] text-slate-500">Số tài khoản cổng</div>
                        <div className="font-mono font-bold text-slate-900">{activeOrder.merchantAccount}</div>
                      </div>
                      <button
                        type="button"
                        onClick={() => copyText(activeOrder.merchantAccount, "STK")}
                        className="rounded border border-slate-300 bg-white px-2 py-1 text-xs font-medium hover:bg-slate-100"
                      >
                        Copy
                      </button>
                    </div>
                    <div className="flex items-center justify-between rounded-lg bg-blue-50 p-2.5 border border-blue-200">
                      <div>
                        <div className="text-[11px] text-blue-600">Nội dung chuyển khoản (Bắt buộc)</div>
                        <div className="font-mono text-base font-bold text-blue-900">{activeOrder.orderCode}</div>
                      </div>
                      <button
                        type="button"
                        onClick={() => copyText(activeOrder.orderCode, "mã lệnh")}
                        className="rounded bg-blue-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-blue-700"
                      >
                        Copy
                      </button>
                    </div>
                    <div className="rounded-lg bg-slate-50 p-2.5">
                      <div className="text-[11px] text-slate-500">Số tiền cần chuyển</div>
                      <div className="text-lg font-bold text-emerald-700">{fmtVnd(activeOrder.amount)} VND</div>
                    </div>
                  </div>
                </div>

                {activeOrder.failureReason && (
                  <div className="rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800">
                    <strong>Ghi chú:</strong> {activeOrder.failureReason}
                  </div>
                )}

                {/* Lab Webhook Simulator */}
                <div className="rounded-xl border border-slate-200 bg-slate-50 p-3.5">
                  <div className="mb-2 text-xs font-bold uppercase tracking-wide text-slate-600">
                    Mô phỏng Webhook Cổng Thanh toán (Test Lab)
                  </div>
                  <div className="flex flex-wrap gap-2">
                    <button
                      type="button"
                      disabled={simLoading !== null}
                      onClick={() => handleSimulate("SUCCESS")}
                      className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50"
                    >
                      {simLoading === "SUCCESS" ? "Đang gọi..." : "Thanh toán đúng"}
                    </button>
                    <button
                      type="button"
                      disabled={simLoading !== null}
                      onClick={() => handleSimulate("WRONG_AMOUNT")}
                      className="rounded-lg bg-orange-500 px-3 py-1.5 text-xs font-semibold text-white hover:bg-orange-600 disabled:opacity-50"
                    >
                      Sai số tiền
                    </button>
                    <button
                      type="button"
                      disabled={simLoading !== null}
                      onClick={() => handleSimulate("WRONG_CONTENT")}
                      className="rounded-lg bg-amber-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-amber-700 disabled:opacity-50"
                    >
                      Sai nội dung
                    </button>
                    <button
                      type="button"
                      disabled={simLoading !== null}
                      onClick={() => handleSimulate("LATE_PAYMENT")}
                      className="rounded-lg bg-purple-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-purple-700 disabled:opacity-50"
                    >
                      Tiền về sau hạn
                    </button>
                    <button
                      type="button"
                      disabled={simLoading !== null}
                      onClick={() => handleSimulate("DUPLICATE")}
                      className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-100 disabled:opacity-50"
                    >
                      Gửi lặp Webhook
                    </button>
                  </div>
                </div>
              </div>
            )}
          </div>
        </div>

        {/* History Table */}
        <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
          <div className="mb-4 flex items-center justify-between">
            <h2 className="text-base font-bold text-slate-900">Lịch sử lệnh nạp tiền</h2>
            <button
              type="button"
              onClick={loadAll}
              className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs font-medium text-slate-600 hover:bg-slate-50"
            >
              Làm mới
            </button>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead>
                <tr className="border-b border-slate-200 text-xs uppercase text-slate-500">
                  <th className="py-2.5 pr-4">Mã lệnh</th>
                  <th className="py-2.5 pr-4">TK nhận</th>
                  <th className="py-2.5 pr-4 text-right">Số tiền</th>
                  <th className="py-2.5 pr-4">Trạng thái</th>
                  <th className="py-2.5 pr-4">Thời gian tạo</th>
                  <th className="py-2.5 pr-4">Hành động</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {orders.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="py-8 text-center text-slate-400">
                      Chưa có lệnh nạp tiền nào.
                    </td>
                  </tr>
                ) : (
                  orders.map((o) => {
                    const badge = STATUS_BADGE[o.status] || { label: o.status, cls: "bg-slate-100 text-slate-700" };
                    return (
                      <tr key={o.id} className="hover:bg-slate-50">
                        <td className="py-3 pr-4 font-mono font-semibold text-slate-900">{o.orderCode}</td>
                        <td className="py-3 pr-4 font-mono text-slate-600">{o.destinationAccountNumber}</td>
                        <td className="py-3 pr-4 text-right font-semibold text-slate-900">
                          {fmtVnd(o.amount)} đ
                          {o.receivedAmount != null && o.receivedAmount !== o.amount && (
                            <div className="text-[11px] text-orange-600">Nhận: {fmtVnd(o.receivedAmount)} đ</div>
                          )}
                        </td>
                        <td className="py-3 pr-4">
                          <span className={`inline-block rounded-full border px-2.5 py-0.5 text-xs font-semibold ${badge.cls}`}>
                            {badge.label}
                          </span>
                        </td>
                        <td className="py-3 pr-4 text-xs text-slate-500">{fmtDate(o.createdAt)}</td>
                        <td className="py-3 pr-4">
                          <button
                            type="button"
                            onClick={() => setActiveOrder(o)}
                            className="text-xs font-semibold text-blue-600 hover:underline"
                          >
                            Xem chi tiết
                          </button>
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </AppShell>
  );
}
