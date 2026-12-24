"use client";

import React, { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import AppShell from "@/components/AppShell";
import TransactionDetailModal from "@/components/TransactionDetailModal";
import {
  Account,
  AccountOpeningRequestItem,
  PageResponse,
  Transaction,
  TransactionDetailResponse,
  apiFetch,
  formatDateTime,
  formatVnd,
} from "@/lib/api";

export default function DashboardPage() {
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [myRequests, setMyRequests] = useState<AccountOpeningRequestItem[]>([]);
  const [recentTx, setRecentTx] = useState<Transaction[]>([]);
  const [selectedDetail, setSelectedDetail] = useState<TransactionDetailResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [submittingReq, setSubmittingReq] = useState(false);
  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");
  const [hideBalances, setHideBalances] = useState(false);

  const loadData = useCallback(async () => {
    setLoading(true);
    try {
      const [accs, reqs, txPage] = await Promise.all([
        apiFetch<Account[]>("/api/v1/accounts"),
        apiFetch<AccountOpeningRequestItem[]>("/api/v1/account-requests/me"),
        apiFetch<PageResponse<Transaction>>("/api/v1/transactions?page=0&size=8"),
      ]);
      setAccounts(accs);
      // Show PENDING/REJECTED requests, and APPROVED requests only on first visit after approval
      const SEEN_KEY = "mb_seen_approved_requests";
      let seenIds: number[] = [];
      try {
        seenIds = JSON.parse(localStorage.getItem(SEEN_KEY) || "[]");
      } catch {
        seenIds = [];
      }
      const visibleReqs = reqs.filter(
        (r) => r.status !== "APPROVED" || !seenIds.includes(r.id)
      );
      const newlySeenApproved = visibleReqs
        .filter((r) => r.status === "APPROVED")
        .map((r) => r.id);
      if (newlySeenApproved.length > 0) {
        localStorage.setItem(
          SEEN_KEY,
          JSON.stringify(Array.from(new Set([...seenIds, ...newlySeenApproved])))
        );
      }
      setMyRequests(visibleReqs);
      setRecentTx(txPage.content);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Không thể tải dữ liệu");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  async function handleSubmitAccountRequest() {
    setError("");
    setMsg("");
    setSubmittingReq(true);
    try {
      await apiFetch<AccountOpeningRequestItem>("/api/v1/account-requests", {
        method: "POST",
        body: JSON.stringify({ requestedAccountType: "PAYMENT" }),
      });
      setMsg("Đã gửi yêu cầu mở Tài khoản Thanh toán! Vui lòng chờ Quản trị viên phê duyệt.");
      await loadData();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Gửi yêu cầu mở tài khoản thất bại");
    } finally {
      setSubmittingReq(false);
    }
  }

  async function handleAccountStatus(acc: Account, status: "FROZEN" | "CLOSED") {
    const label =
      status === "FROZEN"
        ? "khóa tạm thời (Freeze)"
        : "đóng tài khoản (sẽ ẩn khỏi danh sách hoạt động và ngừng giao dịch)";
    if (!confirm(`Bạn chắc chắn muốn ${label} tài khoản ${acc.accountNumber}?`)) return;
    setError("");
    setMsg("");
    try {
      await apiFetch(`/api/v1/accounts/${acc.id}/status`, {
        method: "PATCH",
        body: JSON.stringify({ status }),
      });
      setMsg(
        status === "CLOSED"
          ? `Đã đóng tài khoản ${acc.accountNumber}. Tài khoản đã được gỡ khỏi danh sách hoạt động.`
          : `Đã khóa tạm thời tài khoản ${acc.accountNumber}.`
      );
      await loadData();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Không thể đổi trạng thái");
    }
  }

  async function inspectTransaction(id: string) {
    try {
      const detail = await apiFetch<TransactionDetailResponse>(`/api/v1/transactions/${id}`);
      setSelectedDetail(detail);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Lỗi tải chi tiết giao dịch");
    }
  }

  const paymentTotal = accounts
    .filter((a) => a.accountType === "PAYMENT")
    .reduce((sum, a) => sum + Number(a.balance), 0);

  const savingTotal = accounts
    .filter((a) => a.accountType === "SAVINGS")
    .reduce((sum, a) => sum + Number(a.balance), 0);

  const hasActivePayment = accounts.some((a) => a.accountType === "PAYMENT");
  const hasPendingRequest = myRequests.some((r) => r.status === "PENDING");

  return (
    <AppShell>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Tổng quan Tài khoản Hoạt động</h1>
          <p className="text-sm text-slate-500">
            Số dư khả dụng theo thời gian thực • Đồng bộ hồ sơ khách hàng gốc
          </p>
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

      {/* Account Opening Requests Banner (Issues 1 & 2) */}
      {myRequests.length > 0 && (
        <div className="mt-5 rounded-2xl border border-slate-200 bg-white p-4 shadow-xs">
          <div className="text-xs font-bold uppercase tracking-wider text-slate-500 mb-2">
            Trạng thái Yêu cầu Mở Tài khoản của tôi
          </div>
          <div className="space-y-2">
            {myRequests.slice(0, 3).map((r) => (
              <div
                key={r.id}
                className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-slate-50 px-3.5 py-2.5 text-xs"
              >
                <div>
                  <span className="font-bold text-slate-800">
                    Yêu cầu #{r.id} ({r.requestedAccountType})
                  </span>{" "}
                  <span className="text-slate-500">• Gửi lúc {formatDateTime(r.requestedAt)}</span>
                  {r.status === "REJECTED" && r.rejectionReason && (
                    <div className="mt-0.5 text-red-700 font-medium">
                      Lý do từ chối: {r.rejectionReason}
                    </div>
                  )}
                  {r.status === "APPROVED" && r.createdAccountNumber && (
                    <div className="mt-0.5 text-emerald-700 font-medium">
                      Đã cấp STK: <code className="font-mono font-bold">{r.createdAccountNumber}</code>{" "}
                      (Duyệt bởi @{r.reviewedByUsername} lúc {formatDateTime(r.reviewedAt)})
                    </div>
                  )}
                </div>
                <span
                  className={`rounded-full px-2.5 py-0.5 font-bold ${
                    r.status === "PENDING"
                      ? "bg-amber-100 text-amber-800"
                      : r.status === "APPROVED"
                      ? "bg-emerald-100 text-emerald-800"
                      : "bg-red-100 text-red-800"
                  }`}
                >
                  {r.status === "PENDING"
                    ? "ĐANG CHỜ DUYỆT"
                    : r.status === "APPROVED"
                    ? "ĐÃ DUYỆT"
                    : "TỪ CHỐI"}
                </span>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Asset Overview (Tài sản - Donut Chart + 2 Cards) */}
      {loading ? (
        <div className="mt-6 grid grid-cols-1 gap-6 rounded-2xl border border-slate-200 bg-white p-6 shadow-xs lg:grid-cols-12 items-center animate-pulse">
          <div className="lg:col-span-6 flex flex-col justify-between space-y-6">
            <div className="h-4 w-20 rounded bg-slate-200" />
            <div className="flex justify-center">
              <div className="h-44 w-44 rounded-full border-[18px] border-slate-200" />
            </div>
            <div className="flex flex-wrap items-center gap-4">
              <div className="h-14 w-[230px] rounded-xl bg-slate-200" />
              <div className="space-y-2">
                <div className="h-3 w-36 rounded bg-slate-200" />
                <div className="h-3 w-36 rounded bg-slate-200" />
              </div>
            </div>
          </div>
          <div className="lg:col-span-6 space-y-4">
            <div className="h-24 rounded-2xl bg-slate-200" />
            <div className="h-24 rounded-2xl bg-slate-200" />
          </div>
        </div>
      ) : (() => {
        const paymentCount = accounts.filter((a) => a.accountType === "PAYMENT").length;
        const savingCount = accounts.filter((a) => a.accountType === "SAVINGS").length;
        const totalAsset = paymentTotal + savingTotal;
        const paymentPct = totalAsset > 0 ? Math.round((paymentTotal / totalAsset) * 100) : 100;
        const savingPct = totalAsset > 0 ? 100 - paymentPct : 0;
        const radius = 64;
        const circumference = 2 * Math.PI * radius;
        const paymentStroke = totalAsset > 0 ? (paymentTotal / totalAsset) * circumference : circumference;
        const masked = "•••••••• ₫";

        return (
          <div className="mt-6 grid grid-cols-1 gap-6 rounded-2xl border border-slate-200 bg-white p-6 shadow-xs lg:grid-cols-12 items-center">
            {/* Left: Donut Chart & Total Asset */}
            <div className="lg:col-span-6 flex flex-col justify-between space-y-6">
              <div className="text-sm font-bold text-blue-900">Tài sản</div>

              <div className="flex justify-center">
                <div className="relative h-44 w-44">
                  <svg className="h-full w-full -rotate-90" viewBox="0 0 160 160">
                    <circle
                      cx="80"
                      cy="80"
                      r={radius}
                      fill="transparent"
                      stroke="#7dd3c8"
                      strokeWidth="18"
                    />
                    <circle
                      cx="80"
                      cy="80"
                      r={radius}
                      fill="transparent"
                      stroke="#1d1ed8"
                      strokeWidth="18"
                      strokeDasharray={`${paymentStroke} ${circumference}`}
                    />
                  </svg>
                  <div className="absolute inset-0 flex flex-col items-center justify-center">
                    <span className="text-2xl font-bold text-blue-800">
                      {paymentPct >= savingPct ? `${paymentPct}%` : `${savingPct}%`}
                    </span>
                  </div>
                </div>
              </div>

              <div className="flex flex-wrap items-center gap-4">
                <div className="flex items-center justify-between gap-4 rounded-xl border border-slate-200 px-4 py-2.5 min-w-[230px]">
                  <div>
                    <div className="text-[11px] font-semibold uppercase tracking-wider text-slate-500">
                      TỔNG GIÁ TRỊ TÀI SẢN
                    </div>
                    <div className="mt-0.5 text-base font-bold text-blue-700">
                      {hideBalances ? masked : formatVnd(totalAsset)}
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={() => setHideBalances((v) => !v)}
                    title={hideBalances ? "Hiện số dư" : "Ẩn số dư"}
                    className="rounded-lg p-1.5 text-slate-500 hover:bg-slate-100 hover:text-slate-800"
                  >
                    {hideBalances ? "👁" : "🙈"}
                  </button>
                </div>

                <div className="space-y-1.5 text-xs text-slate-700">
                  <div className="flex items-center gap-2">
                    <span className="h-2.5 w-2.5 rounded-xs bg-[#1d1ed8]" />
                    <span>Số dư tài khoản ({paymentPct}%)</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="h-2.5 w-2.5 rounded-xs bg-[#7dd3c8]" />
                    <span>Tài khoản tiền gửi ({savingPct}%)</span>
                  </div>
                </div>
              </div>
            </div>

            {/* Right: 2 Account Category Cards (excluding Thẻ & Khoản vay) */}
            <div className="lg:col-span-6 space-y-4">
              <Link
                href="/transfer"
                className="flex items-center justify-between rounded-2xl border border-slate-200 bg-white p-5 shadow-2xs transition hover:border-blue-300 hover:shadow-sm"
              >
                <div className="flex items-center gap-4">
                  <div className="flex h-12 w-12 items-center justify-center rounded-xl bg-blue-50 text-2xl">
                    🏛️
                  </div>
                  <div>
                    <div className="text-sm font-medium text-slate-700">
                      Số dư tài khoản ({paymentCount})
                    </div>
                    <div className="mt-0.5 text-xl font-bold text-blue-700">
                      {hideBalances ? masked : formatVnd(paymentTotal)}
                    </div>
                  </div>
                </div>
                <span className="text-lg font-bold text-slate-400">›</span>
              </Link>

              <Link
                href="/savings"
                className="flex items-center justify-between rounded-2xl border border-slate-200 bg-white p-5 shadow-2xs transition hover:border-emerald-300 hover:shadow-sm"
              >
                <div className="flex items-center gap-4">
                  <div className="flex h-12 w-12 items-center justify-center rounded-xl bg-emerald-50 text-2xl">
                    🐷
                  </div>
                  <div>
                    <div className="text-sm font-medium text-slate-700">
                      Tài khoản tiền gửi ({savingCount})
                    </div>
                    <div className="mt-0.5 text-xl font-bold text-blue-700">
                      {hideBalances ? masked : formatVnd(savingTotal)}
                    </div>
                  </div>
                </div>
                <span className="text-lg font-bold text-slate-400">›</span>
              </Link>
            </div>
          </div>
        );
      })()}

      {/* Active Accounts List (Closed accounts hidden automatically - Issue 3) */}
      <div className="mt-8">
        <h2 className="text-lg font-bold text-slate-900 mb-3">Danh sách Tài khoản Đang hoạt động</h2>
        {loading ? (
          <div className="rounded-2xl border border-slate-200 bg-white p-8 text-center text-sm text-slate-500">
            Đang tải danh sách tài khoản...
          </div>
        ) : accounts.length === 0 ? (
          <div className="rounded-2xl border border-slate-200 bg-white p-8 text-center text-sm text-slate-500">
            Bạn chưa có tài khoản hoạt động nào. Hãy gửi yêu cầu mở Tài khoản Thanh toán để Quản trị viên phê duyệt.
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
            {accounts.map((acc) => (
              <div
                key={acc.id}
                className="rounded-2xl border border-slate-200 bg-white p-5 shadow-xs flex flex-col justify-between"
              >
                <div>
                  <div className="flex items-center justify-between">
                    <span
                      className={`rounded-md px-2.5 py-0.5 text-xs font-bold ${
                        acc.accountType === "PAYMENT"
                          ? "bg-blue-100 text-blue-800"
                          : "bg-emerald-100 text-emerald-800"
                      }`}
                    >
                      {acc.accountType === "PAYMENT" ? "TK Thanh toán" : "TK Tiết kiệm"}
                    </span>
                    <span
                      className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                        acc.status === "ACTIVE"
                          ? "bg-emerald-50 text-emerald-700 border border-emerald-200"
                          : "bg-amber-50 text-amber-700 border border-amber-200"
                      }`}
                    >
                      {acc.status}
                    </span>
                  </div>

                  <div className="mt-3 font-mono text-lg font-bold text-slate-900">
                    {acc.accountNumber}
                  </div>
                  <div className="text-xs font-medium text-slate-500">
                    {acc.accountName} {acc.customerCode ? `(${acc.customerCode})` : ""}
                  </div>

                  <div className="mt-4 text-2xl font-bold text-slate-900">
                    {formatVnd(acc.balance)}
                  </div>
                  {acc.accountType === "SAVINGS" && acc.interestRate && (
                    <div className="mt-1 text-xs text-emerald-700">
                      Kỳ hạn {acc.termMonths} tháng • Lãi suất{" "}
                      {(Number(acc.interestRate) * 100).toFixed(2)}%/năm
                    </div>
                  )}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Recent Transactions */}
      <div className="mt-8">
        <div className="flex items-center justify-between mb-3">
          <h2 className="text-lg font-bold text-slate-900">Giao dịch gần đây</h2>
          <Link href="/statements" className="text-sm font-semibold text-blue-600 hover:underline">
            Xem tất cả & Xuất sao kê →
          </Link>
        </div>

        <div className="overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
          <table className="w-full text-left text-sm">
            <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
              <tr>
                <th className="px-4 py-3">Mã tham chiếu</th>
                <th className="px-4 py-3">Loại GD</th>
                <th className="px-4 py-3">Từ TK → Tới TK</th>
                <th className="px-4 py-3 text-right">Số tiền</th>
                <th className="px-4 py-3">Trạng thái</th>
                <th className="px-4 py-3">Thời gian</th>
                <th className="px-4 py-3"></th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {recentTx.length === 0 ? (
                <tr>
                  <td colSpan={7} className="px-4 py-6 text-center text-slate-500">
                    Chưa có giao dịch nào
                  </td>
                </tr>
              ) : (
                recentTx.map((tx) => (
                  <tr key={tx.id} className="hover:bg-slate-50">
                    <td className="px-4 py-3 font-mono text-xs font-semibold text-blue-700">
                      {tx.referenceCode}
                    </td>
                    <td className="px-4 py-3 text-xs font-medium">{tx.type}</td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-600">
                      {tx.sourceAccountNumber || "—"} → {tx.destinationAccountNumber || "—"}
                    </td>
                    <td className="px-4 py-3 text-right font-bold text-slate-900">
                      {formatVnd(tx.amount)}
                    </td>
                    <td className="px-4 py-3">
                      <span
                        className={`rounded-full px-2 py-0.5 text-[11px] font-bold ${
                          tx.status === "SUCCESS"
                            ? "bg-emerald-100 text-emerald-800"
                            : tx.status === "REVERSED"
                            ? "bg-purple-100 text-purple-800"
                            : "bg-slate-100 text-slate-700"
                        }`}
                      >
                        {tx.status}
                      </span>
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-500">
                      {formatDateTime(tx.createdAt)}
                    </td>
                    <td className="px-4 py-3 text-right">
                      <button
                        onClick={() => inspectTransaction(tx.id)}
                        className="text-xs font-semibold text-blue-600 hover:underline"
                      >
                        Bút toán kép
                      </button>
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>

      <TransactionDetailModal detail={selectedDetail} onClose={() => setSelectedDetail(null)} />
    </AppShell>
  );
}
