"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import { ReconciliationReport, apiFetch, formatDateTime, formatVnd } from "@/lib/api";

export default function AdminReconciliationPage() {
  const [report, setReport] = useState<ReconciliationReport | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  const runReconciliation = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const data = await apiFetch<ReconciliationReport>("/api/v1/reconciliation");
      setReport(data);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Đối soát thất bại");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    runReconciliation();
  }, [runReconciliation]);

  return (
    <AppShell requireAdmin>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">
            Đối soát Sổ cái Phân nhóm (SYSTEM • PAYMENT • SAVINGS)
          </h1>
          <p className="mt-1 text-sm text-slate-500">
            Phân tách riêng từng nhóm loại tài khoản với Tổng Nợ, Tổng Có, Số dư nhóm và Tổng cân bằng toàn hệ thống (FR-16 / Issue 7)
          </p>
        </div>
        <button
          onClick={runReconciliation}
          disabled={loading}
          className="rounded-xl bg-blue-600 px-5 py-2.5 text-sm font-semibold text-white shadow hover:bg-blue-700 disabled:opacity-50"
        >
          {loading ? "Đang đối soát..." : "↻ Chạy Đối soát ngay"}
        </button>
      </div>

      {error && (
        <div className="mt-4 rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">
          {error}
        </div>
      )}

      {report && (
        <>
          {/* Grand System Summary Banner */}
          <div
            className={`mt-6 rounded-2xl border p-5 space-y-3 ${
              report.healthy
                ? "border-emerald-300 bg-emerald-50 text-emerald-950"
                : "border-red-300 bg-red-50 text-red-950"
            }`}
          >
            <div className="flex flex-wrap items-center justify-between gap-4">
              <div>
                <div className="text-lg font-bold">
                  {report.healthy
                    ? "✓ TOÀN HỆ THỐNG CÂN BẰNG TUYỆT ĐỐI (100% MATCHED)"
                    : "⚠ PHÁT HIỆN SAI LỆCH SỔ CÁI!"}
                </div>
                <div className="text-xs opacity-80 mt-0.5">
                  Thời điểm đối soát: {formatDateTime(report.checkedAt)} • Tổng số tài khoản kiểm
                  tra: {report.totalAccountsChecked} • Tài khoản lệch:{" "}
                  {report.mismatchedAccountsCount}
                </div>
              </div>
              <div className="text-right font-mono text-sm font-bold">
                <div>
                  ∑ NỢ TOÀN HỆ THỐNG ({formatVnd(report.systemTotalDebit)}) = ∑ CÓ TOÀN HỆ THỐNG (
                  {formatVnd(report.systemTotalCredit)})
                </div>
                <div className="text-xs font-semibold opacity-85 mt-0.5">
                  Số dư Quỹ & Chi phí SYSTEM ({formatVnd(report.totalSystemAssetExpenseBalance)}) =
                  Tổng Số dư Khách hàng PAYMENT + SAVINGS (
                  {formatVnd(report.totalCustomerLiabilityBalance)})
                </div>
              </div>
            </div>
          </div>

          {/* 3 Group Summary Cards */}
          <div className="mt-5 grid grid-cols-1 gap-4 md:grid-cols-3">
            {report.groups?.map((grp) => (
              <div
                key={grp.accountType}
                className="rounded-2xl border border-slate-200 bg-white p-5 shadow-xs space-y-2"
              >
                <div className="flex items-center justify-between">
                  <span
                    className={`rounded-md px-2.5 py-0.5 text-xs font-bold ${
                      grp.accountType === "SYSTEM"
                        ? "bg-purple-100 text-purple-800"
                        : grp.accountType === "PAYMENT"
                        ? "bg-blue-100 text-blue-800"
                        : "bg-emerald-100 text-emerald-800"
                    }`}
                  >
                    Nhóm {grp.accountType} ({grp.accountCount} TK)
                  </span>
                  <span
                    className={`rounded-full px-2 py-0.5 text-[11px] font-bold ${
                      grp.matched
                        ? "bg-emerald-100 text-emerald-800"
                        : "bg-red-100 text-red-800"
                    }`}
                  >
                    {grp.matched ? "KHỚP 100%" : `LỆCH ${grp.mismatchedCount}`}
                  </span>
                </div>
                <div className="text-xs text-slate-600 pt-1">
                  <div className="flex justify-between py-0.5">
                    <span>Tổng Nợ nhóm (DEBIT):</span>
                    <strong className="text-amber-700">{formatVnd(grp.groupTotalDebit)}</strong>
                  </div>
                  <div className="flex justify-between py-0.5">
                    <span>Tổng Có nhóm (CREDIT):</span>
                    <strong className="text-emerald-700">{formatVnd(grp.groupTotalCredit)}</strong>
                  </div>
                  <div className="flex justify-between border-t border-slate-100 pt-1.5 mt-1 text-sm">
                    <span className="font-semibold text-slate-800">Số dư nhóm:</span>
                    <strong className="text-blue-700">
                      {formatVnd(grp.groupComputedBalance)}
                    </strong>
                  </div>
                </div>
              </div>
            ))}
          </div>

          {/* Separate Detailed Table For Each Account Group (Issue 7) */}
          <div className="mt-8 space-y-8">
            {report.groups?.map((grp) => (
              <div key={grp.accountType} className="space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h2 className="text-base font-bold text-slate-900">
                    {grp.groupLabel} — Chuẩn số dư: {grp.normalBalance}
                  </h2>
                  <div className="text-xs font-semibold text-slate-600">
                    Tổng Nợ: <span className="text-amber-700">{formatVnd(grp.groupTotalDebit)}</span>{" "}
                    • Tổng Có:{" "}
                    <span className="text-emerald-700">{formatVnd(grp.groupTotalCredit)}</span> • Số
                    dư nhóm:{" "}
                    <span className="font-bold text-blue-700">
                      {formatVnd(grp.groupComputedBalance)}
                    </span>
                  </div>
                </div>

                <div className="overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
                  <table className="w-full text-left text-sm">
                    <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
                      <tr>
                        <th className="px-4 py-2.5">Số TK</th>
                        <th className="px-4 py-2.5">Tên tài khoản</th>
                        <th className="px-4 py-2.5">Trạng thái</th>
                        <th className="px-4 py-2.5 text-right">Tổng Nợ (DEBIT)</th>
                        <th className="px-4 py-2.5 text-right">Tổng Có (CREDIT)</th>
                        <th className="px-4 py-2.5 text-right">Số dư Sổ cái</th>
                        <th className="px-4 py-2.5 text-right">Số dư Bảng TK</th>
                        <th className="px-4 py-2.5 text-center">Kết quả</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {grp.accounts.length === 0 ? (
                        <tr>
                          <td colSpan={8} className="px-4 py-5 text-center text-xs text-slate-400">
                            Chưa có tài khoản nào thuộc nhóm {grp.accountType}
                          </td>
                        </tr>
                      ) : (
                        grp.accounts.map((item) => (
                          <tr key={item.accountId} className="hover:bg-slate-50">
                            <td className="px-4 py-2.5 font-mono text-xs font-bold text-slate-900">
                              {item.accountNumber}
                            </td>
                            <td className="px-4 py-2.5 font-medium text-slate-800">
                              {item.accountName}
                            </td>
                            <td className="px-4 py-2.5 text-xs">{item.status || "ACTIVE"}</td>
                            <td className="px-4 py-2.5 text-right text-amber-700">
                              {formatVnd(item.totalDebit)}
                            </td>
                            <td className="px-4 py-2.5 text-right text-emerald-700">
                              {formatVnd(item.totalCredit)}
                            </td>
                            <td className="px-4 py-2.5 text-right font-bold text-slate-900">
                              {formatVnd(item.computedLedgerBalance)}
                            </td>
                            <td className="px-4 py-2.5 text-right font-bold text-blue-700">
                              {formatVnd(item.storedBalance)}
                            </td>
                            <td className="px-4 py-2.5 text-center">
                              <span
                                className={`rounded-full px-2.5 py-0.5 text-xs font-bold ${
                                  item.matched
                                    ? "bg-emerald-100 text-emerald-800"
                                    : "bg-red-100 text-red-800"
                                }`}
                              >
                                {item.matched ? "KHỚP" : `LỆCH ${formatVnd(item.discrepancy)}`}
                              </span>
                            </td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
              </div>
            ))}
          </div>
        </>
      )}
    </AppShell>
  );
}
