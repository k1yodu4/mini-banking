"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import TransactionDetailModal from "@/components/TransactionDetailModal";
import {
  AdjustmentRequestItem,
  PageResponse,
  Transaction,
  TransactionDetailResponse,
  apiFetch,
  formatDateTime,
  formatVnd,
  getStoredUser,
  newIdempotencyKey,
} from "@/lib/api";

export default function AdminTransactionsPage() {
  const [activeTab, setActiveTab] = useState<"TRANSACTIONS" | "ADJUSTMENTS">("TRANSACTIONS");

  const [txPage, setTxPage] = useState<PageResponse<Transaction> | null>(null);
  const [page, setPage] = useState(0);
  const [referenceCode, setReferenceCode] = useState("");
  const [type, setType] = useState("");
  const [status, setStatus] = useState("");
  const [detail, setDetail] = useState<TransactionDetailResponse | null>(null);

  // Maker-Checker Adjustment Workflow (Issue 8: replaces Reversal!)
  const [adjustments, setAdjustments] = useState<AdjustmentRequestItem[]>([]);
  const [showCreateAdj, setShowCreateAdj] = useState(false);
  const [adjRefTx, setAdjRefTx] = useState<Transaction | null>(null);
  const [debitAccountNumber, setDebitAccountNumber] = useState("");
  const [creditAccountNumber, setCreditAccountNumber] = useState("");
  const [adjAmount, setAdjAmount] = useState("");
  const [adjReason, setAdjReason] = useState("");

  const [reviewingAdj, setReviewingAdj] = useState<{
    item: AdjustmentRequestItem;
    mode: "APPROVE" | "REJECT";
  } | null>(null);
  const [reviewNote, setReviewNote] = useState("");

  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");
  const currentUser = getStoredUser();

  const loadTx = useCallback(
    async (targetPage = 0) => {
      try {
        const params = new URLSearchParams({
          page: String(targetPage),
          size: "15",
        });
        if (referenceCode.trim()) params.set("referenceCode", referenceCode.trim());
        if (type) params.set("type", type);
        if (status) params.set("status", status);

        const res = await apiFetch<PageResponse<Transaction>>(
          `/api/v1/transactions?${params.toString()}`
        );
        setTxPage(res);
        setPage(targetPage);
      } catch (err: unknown) {
        setError(err instanceof Error ? err.message : "Lỗi tải giao dịch");
      }
    },
    [referenceCode, type, status]
  );

  const loadAdjustments = useCallback(async () => {
    try {
      const list = await apiFetch<AdjustmentRequestItem[]>("/api/v1/adjustments");
      setAdjustments(list);
    } catch {
      // ignore
    }
  }, []);

  useEffect(() => {
    loadTx(0);
    loadAdjustments();
  }, [loadTx, loadAdjustments]);

  function openAdjustmentFromTx(tx: Transaction) {
    setAdjRefTx(tx);
    // Pre-fill opposite debit/credit direction to help Maker draft adjustment accurately
    setDebitAccountNumber(tx.destinationAccountNumber || "");
    setCreditAccountNumber(tx.sourceAccountNumber || "");
    setAdjAmount(String(Number(tx.amount)));
    setAdjReason(`Điều chỉnh sai sót cho giao dịch ${tx.referenceCode}`);
    setShowCreateAdj(true);
  }

  async function handleCreateAdjustment(e: React.FormEvent) {
    e.preventDefault();
    setMsg("");
    setError("");
    try {
      const created = await apiFetch<AdjustmentRequestItem>("/api/v1/adjustments", {
        method: "POST",
        body: JSON.stringify({
          referenceTransactionId: adjRefTx?.id || null,
          debitAccountNumber: debitAccountNumber.trim(),
          creditAccountNumber: creditAccountNumber.trim(),
          amount: Number(adjAmount),
          reason: adjReason.trim(),
        }),
      });
      setShowCreateAdj(false);
      setActiveTab("ADJUSTMENTS");
      setMsg(
        `Đã lập phiếu đề xuất Bút toán Điều chỉnh #${created.id}! Cần một Kiểm soát viên khác (ví dụ tài khoản 'approver') phê duyệt để hạch toán.`
      );
      await loadAdjustments();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Lập phiếu điều chỉnh thất bại");
    }
  }

  async function handleReviewAdjustment(e: React.FormEvent) {
    e.preventDefault();
    if (!reviewingAdj) return;
    setMsg("");
    setError("");
    const { item, mode } = reviewingAdj;
    try {
      if (mode === "APPROVE") {
        const res = await apiFetch<AdjustmentRequestItem>(
          `/api/v1/adjustments/${item.id}/approve`,
          {
            method: "POST",
            headers: { "Idempotency-Key": newIdempotencyKey() },
            body: JSON.stringify({ reviewNote }),
          }
        );
        setMsg(
          `Đã duyệt & hạch toán Bút toán Điều chỉnh #${res.id} → Mã giao dịch: ${res.adjustmentTransactionCode}`
        );
      } else {
        await apiFetch<AdjustmentRequestItem>(`/api/v1/adjustments/${item.id}/reject`, {
          method: "POST",
          body: JSON.stringify({ reviewNote }),
        });
        setMsg(`Đã từ chối đề xuất điều chỉnh #${item.id}`);
      }
      setReviewingAdj(null);
      setReviewNote("");
      await Promise.all([loadAdjustments(), loadTx(page)]);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Xử lý phiếu điều chỉnh thất bại");
    }
  }

  const pendingAdjCount = adjustments.filter((a) => a.status === "PENDING").length;

  return (
    <AppShell requireAdmin>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">
            Lịch sử Giao dịch & Bút toán Điều chỉnh (Maker-Checker)
          </h1>
          <p className="mt-1 text-sm text-slate-500">
            Đã gỡ bỏ chức năng Đảo giao dịch trực tiếp • Xử lý sai sót thông qua Bút toán Điều chỉnh có Kiểm soát viên phê duyệt (Issue 8)
          </p>
        </div>

        <div className="flex gap-2">
          <button
            onClick={() => {
              setAdjRefTx(null);
              setDebitAccountNumber("");
              setCreditAccountNumber("");
              setAdjAmount("");
              setAdjReason("");
              setShowCreateAdj(true);
            }}
            className="rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white hover:bg-blue-700"
          >
            + Lập Bút toán Điều chỉnh
          </button>
        </div>
      </div>

      {/* Tabs */}
      <div className="mt-5 flex gap-2 border-b border-slate-200 pb-2">
        <button
          onClick={() => setActiveTab("TRANSACTIONS")}
          className={`rounded-xl px-4 py-2 text-sm font-semibold ${
            activeTab === "TRANSACTIONS"
              ? "bg-slate-900 text-white"
              : "text-slate-600 hover:bg-slate-100"
          }`}
        >
          Lịch sử Giao dịch Toàn hệ thống
        </button>
        <button
          onClick={() => setActiveTab("ADJUSTMENTS")}
          className={`rounded-xl px-4 py-2 text-sm font-semibold flex items-center gap-2 ${
            activeTab === "ADJUSTMENTS"
              ? "bg-slate-900 text-white"
              : "text-slate-600 hover:bg-slate-100"
          }`}
        >
          <span>Phiếu Bút toán Điều chỉnh</span>
          {pendingAdjCount > 0 && (
            <span className="rounded-full bg-amber-400 px-2 py-0.5 text-xs font-bold text-slate-950">
              {pendingAdjCount} chờ duyệt
            </span>
          )}
        </button>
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

      {activeTab === "TRANSACTIONS" && (
        <>
          <div className="mt-5 grid grid-cols-1 gap-3 rounded-2xl border border-slate-200 bg-white p-4 sm:grid-cols-3">
            <input
              type="text"
              value={referenceCode}
              onChange={(e) => setReferenceCode(e.target.value)}
              placeholder="Tìm theo mã tham chiếu (TXN-...)"
              className="rounded-xl border border-slate-300 px-3 py-2 font-mono text-sm"
            />
            <select
              value={type}
              onChange={(e) => setType(e.target.value)}
              className="rounded-xl border border-slate-300 px-3 py-2 text-sm"
            >
              <option value="">Tất cả loại giao dịch</option>
              <option value="INITIAL_DEPOSIT">INITIAL_DEPOSIT</option>
              <option value="INTERNAL_TRANSFER">INTERNAL_TRANSFER</option>
              <option value="SAVING_DEPOSIT">SAVING_DEPOSIT</option>
              <option value="SAVING_SETTLEMENT">SAVING_SETTLEMENT</option>
              <option value="ADJUSTMENT">ADJUSTMENT (Điều chỉnh)</option>
              <option value="REVERSAL">REVERSAL (Lịch sử cũ)</option>
            </select>
            <select
              value={status}
              onChange={(e) => setStatus(e.target.value)}
              className="rounded-xl border border-slate-300 px-3 py-2 text-sm"
            >
              <option value="">Tất cả trạng thái</option>
              <option value="SUCCESS">SUCCESS</option>
              <option value="PENDING">PENDING</option>
              <option value="FAILED">FAILED</option>
              <option value="REVERSED">REVERSED (Lịch sử cũ)</option>
            </select>
          </div>

          <div className="mt-5 overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
                <tr>
                  <th className="px-4 py-3">Mã tham chiếu</th>
                  <th className="px-4 py-3">Loại</th>
                  <th className="px-4 py-3">Từ TK → Tới TK</th>
                  <th className="px-4 py-3 text-right">Số tiền</th>
                  <th className="px-4 py-3">Trạng thái</th>
                  <th className="px-4 py-3">Thời gian</th>
                  <th className="px-4 py-3 text-right">Thao tác</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {txPage?.content.map((tx) => (
                  <tr key={tx.id} className="hover:bg-slate-50">
                    <td className="px-4 py-3 font-mono text-xs font-bold text-blue-700">
                      {tx.referenceCode}
                    </td>
                    <td className="px-4 py-3 text-xs font-semibold">{tx.type}</td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-600">
                      {tx.sourceAccountNumber || "—"} → {tx.destinationAccountNumber || "—"}
                    </td>
                    <td className="px-4 py-3 text-right font-bold">{formatVnd(tx.amount)}</td>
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
                    <td className="px-4 py-3 text-right space-x-2">
                      <button
                        onClick={async () => {
                          const d = await apiFetch<TransactionDetailResponse>(
                            `/api/v1/transactions/${tx.id}`
                          );
                          setDetail(d);
                        }}
                        className="text-xs font-semibold text-blue-600 hover:underline"
                      >
                        Xem Bút toán
                      </button>
                      {tx.status === "SUCCESS" && tx.type === "INTERNAL_TRANSFER" && (
                        <button
                          onClick={() => openAdjustmentFromTx(tx)}
                          className="rounded-lg border border-blue-200 bg-blue-50 px-2.5 py-1 text-xs font-semibold text-blue-700 hover:bg-blue-100"
                        >
                          Đề xuất Điều chỉnh
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}

      {activeTab === "ADJUSTMENTS" && (
        <div className="mt-5 overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
          <table className="w-full text-left text-sm">
            <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
              <tr>
                <th className="px-4 py-3">Phiếu #</th>
                <th className="px-4 py-3">Bút toán Nợ → Có</th>
                <th className="px-4 py-3 text-right">Số tiền</th>
                <th className="px-4 py-3">Lý do & GD gốc</th>
                <th className="px-4 py-3">Người lập (Maker)</th>
                <th className="px-4 py-3">Trạng thái / Người duyệt</th>
                <th className="px-4 py-3 text-right">Phê duyệt (Checker)</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {adjustments.length === 0 ? (
                <tr>
                  <td colSpan={7} className="px-4 py-8 text-center text-slate-500">
                    Chưa có phiếu đề xuất bút toán điều chỉnh nào.
                  </td>
                </tr>
              ) : (
                adjustments.map((adj) => (
                  <tr key={adj.id} className="hover:bg-slate-50">
                    <td className="px-4 py-3 font-mono text-xs font-bold">#{adj.id}</td>
                    <td className="px-4 py-3 font-mono text-xs">
                      Nợ <strong>{adj.debitAccountNumber}</strong> → Có{" "}
                      <strong>{adj.creditAccountNumber}</strong>
                    </td>
                    <td className="px-4 py-3 text-right font-bold">{formatVnd(adj.amount)}</td>
                    <td className="px-4 py-3 text-xs">
                      <div className="font-medium text-slate-800">{adj.reason}</div>
                      {adj.referenceTransactionCode && (
                        <div className="font-mono text-blue-700">
                          Ref: {adj.referenceTransactionCode}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-3 text-xs">
                      <div className="font-semibold">@{adj.createdByUsername}</div>
                      <div className="text-slate-500">{formatDateTime(adj.createdAt)}</div>
                    </td>
                    <td className="px-4 py-3 text-xs">
                      <span
                        className={`rounded-full px-2.5 py-0.5 font-bold ${
                          adj.status === "PENDING"
                            ? "bg-amber-100 text-amber-800"
                            : adj.status === "APPROVED"
                            ? "bg-emerald-100 text-emerald-800"
                            : "bg-red-100 text-red-800"
                        }`}
                      >
                        {adj.status}
                      </span>
                      {adj.reviewedByUsername && (
                        <div className="mt-1 text-slate-600">
                          Checker: @{adj.reviewedByUsername}
                        </div>
                      )}
                      {adj.adjustmentTransactionCode && (
                        <div className="font-mono font-bold text-emerald-700">
                          {adj.adjustmentTransactionCode}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-3 text-right space-x-1.5">
                      {adj.status === "PENDING" && (
                        <>
                          <button
                            onClick={() => {
                              setReviewingAdj({ item: adj, mode: "APPROVE" });
                              setReviewNote("Đồng ý hạch toán điều chỉnh");
                            }}
                            disabled={currentUser?.id === adj.createdByUserId}
                            title={
                              currentUser?.id === adj.createdByUserId
                                ? "Người lập không được tự duyệt (Đăng nhập tài khoản 'approver' để duyệt)"
                                : "Duyệt điều chỉnh"
                            }
                            className="rounded-lg bg-emerald-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-40"
                          >
                            Duyệt
                          </button>
                          <button
                            onClick={() => {
                              setReviewingAdj({ item: adj, mode: "REJECT" });
                              setReviewNote("");
                            }}
                            className="rounded-lg border border-red-300 bg-red-50 px-2.5 py-1 text-xs font-semibold text-red-700"
                          >
                            Từ chối
                          </button>
                        </>
                      )}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      )}

      {/* Create Adjustment Proposal Modal */}
      {showCreateAdj && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form
            onSubmit={handleCreateAdjustment}
            className="w-full max-w-md rounded-2xl bg-white p-6 shadow-2xl space-y-3"
          >
            <h3 className="text-lg font-bold text-slate-900">
              Lập Đề xuất Bút toán Điều chỉnh (Maker)
            </h3>
            {adjRefTx && (
              <div className="rounded-lg bg-blue-50 px-3 py-2 text-xs text-blue-800">
                Tham chiếu GD gốc: <code className="font-mono font-bold">{adjRefTx.referenceCode}</code>
              </div>
            )}
            <div>
              <label className="block text-xs font-semibold text-slate-600">
                Số TK Ghi Nợ (Trừ tiền) *
              </label>
              <input
                type="text"
                required
                value={debitAccountNumber}
                onChange={(e) => setDebitAccountNumber(e.target.value)}
                className="mt-1 w-full rounded-xl border px-3 py-2 font-mono text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">
                Số TK Ghi Có (Cộng tiền) *
              </label>
              <input
                type="text"
                required
                value={creditAccountNumber}
                onChange={(e) => setCreditAccountNumber(e.target.value)}
                className="mt-1 w-full rounded-xl border px-3 py-2 font-mono text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">
                Số tiền điều chỉnh (VND) *
              </label>
              <input
                type="number"
                min={1}
                required
                value={adjAmount}
                onChange={(e) => setAdjAmount(e.target.value)}
                className="mt-1 w-full rounded-xl border px-3 py-2 font-bold text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">
                Lý do lập bút toán điều chỉnh *
              </label>
              <textarea
                rows={2}
                required
                value={adjReason}
                onChange={(e) => setAdjReason(e.target.value)}
                className="mt-1 w-full rounded-xl border px-3 py-2 text-sm"
              />
            </div>
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setShowCreateAdj(false)}
                className="rounded-xl border px-4 py-2 text-sm"
              >
                Hủy
              </button>
              <button
                type="submit"
                className="rounded-xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white"
              >
                Gửi chờ Kiểm soát viên duyệt
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Review Adjustment Modal */}
      {reviewingAdj && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form
            onSubmit={handleReviewAdjustment}
            className="w-full max-w-md rounded-2xl bg-white p-6 shadow-2xl space-y-3"
          >
            <h3 className="text-lg font-bold text-slate-900">
              {reviewingAdj.mode === "APPROVE" ? "Phê duyệt" : "Từ chối"} Bút toán Điều chỉnh #
              {reviewingAdj.item.id}
            </h3>
            <div>
              <label className="block text-xs font-semibold text-slate-600">
                Ý kiến Kiểm soát viên (Checker) *
              </label>
              <textarea
                rows={2}
                required
                value={reviewNote}
                onChange={(e) => setReviewNote(e.target.value)}
                className="mt-1 w-full rounded-xl border px-3 py-2 text-sm"
              />
            </div>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setReviewingAdj(null)}
                className="rounded-xl border px-4 py-2 text-sm"
              >
                Hủy
              </button>
              <button
                type="submit"
                className={`rounded-xl px-4 py-2 text-sm font-semibold text-white ${
                  reviewingAdj.mode === "APPROVE" ? "bg-emerald-600" : "bg-red-600"
                }`}
              >
                Xác nhận
              </button>
            </div>
          </form>
        </div>
      )}

      <TransactionDetailModal detail={detail} onClose={() => setDetail(null)} />
    </AppShell>
  );
}
