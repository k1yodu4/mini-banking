"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import TransactionDetailModal from "@/components/TransactionDetailModal";
import {
  Account,
  PageResponse,
  Transaction,
  TransactionDetailResponse,
  apiFetch,
  downloadAuthenticatedFile,
  formatDateTime,
  formatVnd,
} from "@/lib/api";

export default function StatementsPage() {
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [accountId, setAccountId] = useState<string>("");
  const [type, setType] = useState<string>("");
  const [referenceCode, setReferenceCode] = useState<string>("");
  const [fromDate, setFromDate] = useState<string>(() => {
    const d = new Date();
    d.setMonth(d.getMonth() - 1);
    return d.toISOString().slice(0, 10);
  });
  const [toDate, setToDate] = useState<string>(() => new Date().toISOString().slice(0, 10));

  const [txPage, setTxPage] = useState<PageResponse<Transaction> | null>(null);
  const [page, setPage] = useState(0);
  const [detail, setDetail] = useState<TransactionDetailResponse | null>(null);
  const [error, setError] = useState("");

  useEffect(() => {
    apiFetch<Account[]>("/api/v1/accounts")
      .then((list) => {
        setAccounts(list);
        if (list.length > 0) setAccountId(String(list[0].id));
      })
      .catch(() => {});
  }, []);

  const search = useCallback(
    async (targetPage = 0) => {
      setError("");
      try {
        const params = new URLSearchParams();
        if (accountId) params.set("accountId", accountId);
        if (type) params.set("type", type);
        if (referenceCode.trim()) params.set("referenceCode", referenceCode.trim());
        if (fromDate) params.set("fromDate", fromDate);
        if (toDate) params.set("toDate", toDate);
        params.set("page", String(targetPage));
        params.set("size", "15");

        const res = await apiFetch<PageResponse<Transaction>>(
          `/api/v1/transactions?${params.toString()}`
        );
        setTxPage(res);
        setPage(targetPage);
      } catch (err: unknown) {
        setError(err instanceof Error ? err.message : "Lỗi tra cứu lịch sử giao dịch");
      }
    },
    [accountId, type, referenceCode, fromDate, toDate]
  );

  useEffect(() => {
    search(0);
  }, [search]);

  async function handleExport(format: "PDF" | "CSV") {
    if (!accountId) {
      setError("Vui lòng chọn 1 tài khoản cụ thể để xuất sao kê PDF/CSV");
      return;
    }
    setError("");
    try {
      const params = new URLSearchParams({
        accountId,
        fromDate,
        toDate,
        format,
      });
      await downloadAuthenticatedFile(
        `/api/v1/statements/export?${params.toString()}`,
        `statement_${accountId}.${format.toLowerCase()}`
      );
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Xuất sao kê thất bại");
    }
  }

  return (
    <AppShell>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Lịch sử Giao dịch & Xuất Sao kê</h1>
          <p className="mt-1 text-sm text-slate-500">
            Tra cứu theo tài khoản, kỳ hạn, mã tham chiếu và tải sao kê PDF / CSV (FR-14, FR-15)
          </p>
        </div>

        <div className="flex gap-2">
          <button
            onClick={() => handleExport("CSV")}
            className="rounded-xl border border-emerald-600 bg-emerald-50 px-4 py-2 text-sm font-semibold text-emerald-800 hover:bg-emerald-100"
          >
            ⬇ Xuất Sao kê CSV
          </button>
          <button
            onClick={() => handleExport("PDF")}
            className="rounded-xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white shadow-xs hover:bg-blue-700"
          >
            ⬇ Xuất Sao kê PDF
          </button>
        </div>
      </div>

      {/* Filter Bar */}
      <div className="mt-6 grid grid-cols-1 gap-3 rounded-2xl border border-slate-200 bg-white p-4 shadow-xs sm:grid-cols-5">
        <div>
          <label className="block text-[11px] font-bold uppercase text-slate-500">Tài khoản</label>
          <select
            value={accountId}
            onChange={(e) => setAccountId(e.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-2.5 py-2 text-sm"
          >
            <option value="">Tất cả tài khoản của tôi</option>
            {accounts.map((a) => (
              <option key={a.id} value={a.id}>
                {a.accountNumber} ({a.accountType})
              </option>
            ))}
          </select>
        </div>

        <div>
          <label className="block text-[11px] font-bold uppercase text-slate-500">
            Loại giao dịch
          </label>
          <select
            value={type}
            onChange={(e) => setType(e.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-2.5 py-2 text-sm"
          >
            <option value="">Tất cả</option>
            <option value="INTERNAL_TRANSFER">INTERNAL_TRANSFER</option>
            <option value="INITIAL_DEPOSIT">INITIAL_DEPOSIT</option>
            <option value="SAVING_DEPOSIT">SAVING_DEPOSIT</option>
            <option value="SAVING_SETTLEMENT">SAVING_SETTLEMENT</option>
            <option value="REVERSAL">REVERSAL</option>
          </select>
        </div>

        <div>
          <label className="block text-[11px] font-bold uppercase text-slate-500">Từ ngày</label>
          <input
            type="date"
            value={fromDate}
            onChange={(e) => setFromDate(e.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-2.5 py-2 text-sm"
          />
        </div>

        <div>
          <label className="block text-[11px] font-bold uppercase text-slate-500">Đến ngày</label>
          <input
            type="date"
            value={toDate}
            onChange={(e) => setToDate(e.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-2.5 py-2 text-sm"
          />
        </div>

        <div>
          <label className="block text-[11px] font-bold uppercase text-slate-500">
            Mã tham chiếu
          </label>
          <input
            type="text"
            value={referenceCode}
            onChange={(e) => setReferenceCode(e.target.value)}
            placeholder="TXN-..."
            className="mt-1 w-full rounded-lg border border-slate-300 px-2.5 py-2 font-mono text-sm"
          />
        </div>
      </div>

      {error && (
        <div className="mt-4 rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">
          {error}
        </div>
      )}

      {/* Results Table */}
      <div className="mt-5 overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
        <table className="w-full text-left text-sm">
          <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
            <tr>
              <th className="px-4 py-3">Mã tham chiếu</th>
              <th className="px-4 py-3">Loại GD</th>
              <th className="px-4 py-3">TK Nguồn → TK Đích</th>
              <th className="px-4 py-3 text-right">Số tiền</th>
              <th className="px-4 py-3">Trạng thái</th>
              <th className="px-4 py-3">Thời gian</th>
              <th className="px-4 py-3 text-right">Sổ cái</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {!txPage || txPage.content.length === 0 ? (
              <tr>
                <td colSpan={7} className="px-4 py-8 text-center text-slate-500">
                  Không tìm thấy giao dịch nào khớp bộ lọc.
                </td>
              </tr>
            ) : (
              txPage.content.map((tx) => (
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
                      onClick={async () => {
                        const d = await apiFetch<TransactionDetailResponse>(
                          `/api/v1/transactions/${tx.id}`
                        );
                        setDetail(d);
                      }}
                      className="text-xs font-semibold text-blue-600 hover:underline"
                    >
                      Chi tiết giao dịch
                    </button>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>

        {txPage && txPage.totalPages > 1 && (
          <div className="flex items-center justify-between border-t border-slate-200 px-4 py-3 text-xs text-slate-600">
            <span>
              Trang {page + 1} / {txPage.totalPages} ({txPage.totalElements} giao dịch)
            </span>
            <div className="flex gap-2">
              <button
                disabled={page === 0}
                onClick={() => search(page - 1)}
                className="rounded border px-3 py-1 disabled:opacity-40"
              >
                Trước
              </button>
              <button
                disabled={page + 1 >= txPage.totalPages}
                onClick={() => search(page + 1)}
                className="rounded border px-3 py-1 disabled:opacity-40"
              >
                Sau
              </button>
            </div>
          </div>
        )}
      </div>

      <TransactionDetailModal detail={detail} onClose={() => setDetail(null)} />
    </AppShell>
  );
}
