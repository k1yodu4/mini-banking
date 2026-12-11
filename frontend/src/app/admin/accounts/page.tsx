"use client";

import React, { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import AppShell from "@/components/AppShell";
import TransactionDetailModal from "@/components/TransactionDetailModal";
import {
  Account,
  TransactionDetailResponse,
  apiFetch,
  formatVnd,
  newIdempotencyKey,
} from "@/lib/api";

export default function AdminAccountsPage() {
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [includeSystem, setIncludeSystem] = useState(true);

  // Initial deposit modal (FR-09)
  const [fundingAcc, setFundingAcc] = useState<Account | null>(null);
  const [fundAmount, setFundAmount] = useState("10000000");
  const [fundDesc, setFundDesc] = useState("");
  const [receipt, setReceipt] = useState<TransactionDetailResponse | null>(null);

  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");

  const loadData = useCallback(async () => {
    try {
      const accs = await apiFetch<Account[]>(`/api/v1/accounts?includeSystem=${includeSystem}`);
      setAccounts(accs);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Không thể tải danh sách tài khoản");
    }
  }, [includeSystem]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  async function handleFundBalance(e: React.FormEvent) {
    e.preventDefault();
    if (!fundingAcc) return;
    setMsg("");
    setError("");
    try {
      const res = await apiFetch<TransactionDetailResponse>(
        `/api/v1/accounts/${fundingAcc.id}/initial-deposit`,
        {
          method: "POST",
          headers: { "Idempotency-Key": newIdempotencyKey() },
          body: JSON.stringify({
            amount: Number(fundAmount),
            description: fundDesc || undefined,
          }),
        }
      );
      setFundingAcc(null);
      setReceipt(res);
      setMsg(`Đã khởi tạo số dư ${formatVnd(fundAmount)} cho TK ${fundingAcc.accountNumber}`);
      await loadData();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Khởi tạo số dư thất bại");
    }
  }

  async function handleChangeStatus(acc: Account, status: "ACTIVE" | "FROZEN" | "CLOSED") {
    if (status === "CLOSED") {
      if (
        !confirm(
          `Xác nhận đóng tài khoản ${acc.accountNumber}? Tài khoản sẽ biến mất khỏi danh sách hoạt động và không thể giao dịch nữa (dữ liệu sổ cái vẫn được bảo toàn).`
        )
      ) {
        return;
      }
    }
    setMsg("");
    setError("");
    try {
      await apiFetch(`/api/v1/accounts/${acc.id}/status`, {
        method: "PATCH",
        body: JSON.stringify({ status }),
      });
      setMsg(
        status === "CLOSED"
          ? `Đã đóng mềm tài khoản ${acc.accountNumber} và gỡ khỏi danh sách hoạt động.`
          : `Đã đổi trạng thái tài khoản ${acc.accountNumber} sang ${status}`
      );
      await loadData();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Cập nhật trạng thái thất bại");
    }
  }

  return (
    <AppShell requireAdmin>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">
            Quản lý Tài khoản Đang Hoạt động & Khởi tạo Vốn
          </h1>
          <p className="mt-1 text-sm text-slate-500">
            Đồng bộ trực tiếp với Hồ sơ Khách hàng gốc (`customerId`) • Tài khoản đã đóng tự động ẩn khỏi danh sách hoạt động
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-3">
          <Link
            href="/admin/account-requests"
            className="rounded-xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white shadow-xs hover:bg-blue-700"
          >
            → Đi tới Trang Duyệt Mở Tài khoản
          </Link>
          <label className="flex items-center gap-2 text-sm text-slate-700 bg-white border border-slate-200 px-3.5 py-2 rounded-xl">
            <input
              type="checkbox"
              checked={includeSystem}
              onChange={(e) => setIncludeSystem(e.target.checked)}
            />
            <span>Hiển thị TK Hệ thống (SYSTEM)</span>
          </label>
        </div>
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

      {/* Active Accounts Table */}
      <div className="mt-6 overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
        <table className="w-full text-left text-sm">
          <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
            <tr>
              <th className="px-4 py-3">ID</th>
              <th className="px-4 py-3">Số Tài khoản</th>
              <th className="px-4 py-3">Chủ Tài khoản (Từ Hồ sơ Gốc)</th>
              <th className="px-4 py-3">Loại</th>
              <th className="px-4 py-3">Trạng thái</th>
              <th className="px-4 py-3 text-right">Số dư</th>
              <th className="px-4 py-3 text-right">Thao tác nghiệp vụ</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {accounts.map((acc) => (
              <tr key={acc.id} className="hover:bg-slate-50">
                <td className="px-4 py-3 font-mono text-xs text-slate-500">#{acc.id}</td>
                <td className="px-4 py-3 font-mono font-bold text-slate-900">
                  {acc.accountNumber}
                </td>
                <td className="px-4 py-3">
                  <div className="font-semibold text-slate-900">{acc.accountName}</div>
                  {acc.customerCode && (
                    <div className="text-xs text-slate-500">
                      <span className="font-mono font-semibold text-blue-700">
                        {acc.customerCode}
                      </span>
                      {acc.nationalId ? ` • CCCD: ${acc.nationalId}` : ""}
                    </div>
                  )}
                </td>
                <td className="px-4 py-3 text-xs">
                  <span
                    className={`rounded px-2 py-0.5 font-bold ${
                      acc.accountType === "SYSTEM"
                        ? "bg-purple-100 text-purple-800"
                        : acc.accountType === "PAYMENT"
                        ? "bg-blue-100 text-blue-800"
                        : "bg-emerald-100 text-emerald-800"
                    }`}
                  >
                    {acc.accountType}
                  </span>
                </td>
                <td className="px-4 py-3 text-xs font-bold">{acc.status}</td>
                <td className="px-4 py-3 text-right font-bold text-slate-900">
                  {formatVnd(acc.balance)}
                </td>
                <td className="px-4 py-3 text-right space-x-1.5">
                  {acc.accountType === "PAYMENT" && acc.status === "ACTIVE" && (
                    <button
                      onClick={() => {
                        setFundingAcc(acc);
                        setFundDesc(`Nạp vốn khởi tạo TK ${acc.accountNumber}`);
                      }}
                      className="rounded-lg bg-emerald-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-emerald-700"
                    >
                      + Khởi tạo số dư
                    </button>
                  )}
                  {acc.accountType !== "SYSTEM" && acc.status === "ACTIVE" && (
                    <button
                      onClick={() => handleChangeStatus(acc, "FROZEN")}
                      className="rounded-lg border border-amber-300 bg-amber-50 px-2.5 py-1 text-xs font-semibold text-amber-800 hover:bg-amber-100"
                    >
                      Freeze
                    </button>
                  )}
                  {acc.accountType !== "SYSTEM" && acc.status === "FROZEN" && (
                    <button
                      onClick={() => handleChangeStatus(acc, "ACTIVE")}
                      className="rounded-lg border border-blue-300 bg-blue-50 px-2.5 py-1 text-xs font-semibold text-blue-800 hover:bg-blue-100"
                    >
                      Unfreeze
                    </button>
                  )}
                  {acc.accountType !== "SYSTEM" && (
                    <button
                      onClick={() => handleChangeStatus(acc, "CLOSED")}
                      disabled={Number(acc.balance) !== 0}
                      title={
                        Number(acc.balance) !== 0
                          ? "Chỉ có thể đóng tài khoản khi số dư bằng 0"
                          : "Đóng tài khoản"
                      }
                      className="rounded-lg border border-red-200 bg-red-50 px-2.5 py-1 text-xs font-semibold text-red-700 hover:bg-red-100 disabled:opacity-40"
                    >
                      Đóng TK
                    </button>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {/* Initial Deposit Modal (FR-09) */}
      {fundingAcc && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form
            onSubmit={handleFundBalance}
            className="w-full max-w-md rounded-2xl bg-white p-6 shadow-2xl space-y-4"
          >
            <h3 className="text-lg font-bold text-slate-900">
              Khởi tạo số dư (FR-09) — {fundingAcc.accountNumber}
            </h3>
            <p className="text-xs text-slate-500">
              Hệ thống sẽ sinh bút toán kép: Ghi Nợ <code>SYSTEM_CASH_VAULT</code> / Ghi Có{" "}
              <code>{fundingAcc.accountNumber}</code>.
            </p>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Số tiền (VND)</label>
              <input
                type="number"
                min={1000}
                required
                value={fundAmount}
                onChange={(e) => setFundAmount(e.target.value)}
                className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-base font-bold"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Diễn giải</label>
              <input
                type="text"
                value={fundDesc}
                onChange={(e) => setFundDesc(e.target.value)}
                className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
              />
            </div>
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setFundingAcc(null)}
                className="rounded-xl border px-4 py-2 text-sm"
              >
                Hủy
              </button>
              <button
                type="submit"
                className="rounded-xl bg-emerald-600 px-4 py-2 text-sm font-semibold text-white"
              >
                Xác nhận Hạch toán
              </button>
            </div>
          </form>
        </div>
      )}

      <TransactionDetailModal detail={receipt} onClose={() => setReceipt(null)} />
    </AppShell>
  );
}
