"use client";

import React from "react";
import { TransactionDetailResponse, formatDateTime, formatVnd } from "@/lib/api";

interface Props {
  detail: TransactionDetailResponse | null;
  onClose: () => void;
}

export default function TransactionDetailModal({ detail, onClose }: Props) {
  if (!detail) return null;
  const { transaction: tx, entries } = detail;

  const totalDebit = entries
    .filter((e) => e.entryType === "DEBIT")
    .reduce((acc, e) => acc + Number(e.amount), 0);
  const totalCredit = entries
    .filter((e) => e.entryType === "CREDIT")
    .reduce((acc, e) => acc + Number(e.amount), 0);
  const showEntryId = entries.some((e) => e.id !== undefined && e.id !== null);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-xs">
      <div className="w-full max-w-3xl rounded-2xl bg-white p-6 shadow-2xl border border-slate-200 max-h-[90vh] overflow-y-auto">
        <div className="flex items-start justify-between border-b border-slate-200 pb-4">
          <div>
            <span className="text-xs font-semibold uppercase tracking-wider text-blue-600">
              Chi tiết Giao dịch & Bút toán Ghi kép (FR-12)
            </span>
            <h3 className="mt-1 text-xl font-bold text-slate-900">{tx.referenceCode}</h3>
          </div>
          <button
            onClick={onClose}
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
          >
            ✕
          </button>
        </div>

        <div className="mt-4 grid grid-cols-2 gap-4 rounded-xl bg-slate-50 p-4 text-sm sm:grid-cols-3">
          <div>
            <div className="text-xs text-slate-500">Loại giao dịch</div>
            <div className="font-semibold text-slate-900">{tx.type}</div>
          </div>
          <div>
            <div className="text-xs text-slate-500">Trạng thái</div>
            <div className="font-semibold text-slate-900">{tx.status}</div>
          </div>
          <div>
            <div className="text-xs text-slate-500">Số tiền</div>
            <div className="font-bold text-blue-700">{formatVnd(tx.amount)}</div>
          </div>
          <div>
            <div className="text-xs text-slate-500">Tài khoản nguồn</div>
            <div className="font-mono text-slate-800">{tx.sourceAccountNumber || "—"}</div>
          </div>
          <div>
            <div className="text-xs text-slate-500">Tài khoản đích</div>
            <div className="font-mono text-slate-800">{tx.destinationAccountNumber || "—"}</div>
          </div>
          <div>
            <div className="text-xs text-slate-500">Thời gian</div>
            <div className="text-slate-800">{formatDateTime(tx.createdAt)}</div>
          </div>
          <div className="col-span-2 sm:col-span-3">
            <div className="text-xs text-slate-500">Diễn giải</div>
            <div className="text-slate-800">{tx.description || "—"}</div>
          </div>
          {tx.idempotencyKey && (
            <div className="col-span-2 sm:col-span-3">
              <div className="text-xs text-slate-500">Idempotency-Key (NFR 2.3)</div>
              <div className="font-mono text-xs text-slate-600">{tx.idempotencyKey}</div>
            </div>
          )}
        </div>

        <div className="mt-5">
          <div className="flex items-center justify-between mb-2">
            <h4 className="text-sm font-bold text-slate-800">
              {showEntryId
                ? "Bảng Bút toán Sổ cái (ledger_entries - Append-only)"
                : "Chi tiết dòng tiền giao dịch"}
            </h4>
            <span className="rounded-full bg-emerald-100 px-3 py-0.5 text-xs font-semibold text-emerald-800">
              {showEntryId
                ? `∑ Nợ (${formatVnd(totalDebit)}) = ∑ Có (${formatVnd(totalCredit)})`
                : `Tổng tiền giao dịch: ${formatVnd(totalCredit)}`}
            </span>
          </div>

          <div className="overflow-x-auto rounded-xl border border-slate-200">
            <table className="w-full text-left text-sm">
              <thead className="bg-slate-100 text-xs uppercase text-slate-600">
                <tr>
                  {showEntryId && <th className="px-3 py-2.5">Entry ID</th>}
                  <th className="px-3 py-2.5">Số Tài khoản</th>
                  <th className="px-3 py-2.5">{showEntryId ? "Vế (Nợ/Có)" : "Biến động"}</th>
                  <th className="px-3 py-2.5 text-right">Số tiền</th>
                  <th className="px-3 py-2.5 text-right">Số dư sau GD</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {entries.map((entry, idx) => (
                  <tr key={entry.id ?? idx} className="hover:bg-slate-50">
                    {showEntryId && (
                      <td className="px-3 py-2.5 font-mono text-xs text-slate-500">#{entry.id}</td>
                    )}
                    <td className="px-3 py-2.5 font-mono font-medium text-slate-900">
                      {entry.accountNumber}
                    </td>
                    <td className="px-3 py-2.5">
                      <span
                        className={`inline-block rounded-md px-2 py-0.5 text-xs font-bold ${
                          entry.entryType === "DEBIT"
                            ? "bg-amber-100 text-amber-800"
                            : "bg-emerald-100 text-emerald-800"
                        }`}
                      >
                        {showEntryId
                          ? entry.entryType
                          : entry.entryType === "DEBIT"
                          ? "Tiền ra (-)"
                          : "Tiền vào (+)"}
                      </span>
                    </td>
                    <td className="px-3 py-2.5 text-right font-semibold text-slate-900">
                      {!showEntryId && (entry.entryType === "DEBIT" ? "-" : "+")}
                      {formatVnd(entry.amount)}
                    </td>
                    <td className="px-3 py-2.5 text-right text-slate-600">
                      {entry.balanceAfter !== undefined && entry.balanceAfter !== null ? (
                        formatVnd(entry.balanceAfter)
                      ) : (
                        <span className="text-xs italic text-slate-400">Bảo mật</span>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        <div className="mt-5 flex justify-end">
          <button
            onClick={onClose}
            className="rounded-xl bg-slate-900 px-5 py-2 text-sm font-semibold text-white hover:bg-slate-800"
          >
            Đóng
          </button>
        </div>
      </div>
    </div>
  );
}
