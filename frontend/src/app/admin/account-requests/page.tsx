"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import { AccountOpeningRequestItem, apiFetch, formatDateTime } from "@/lib/api";

export default function AdminAccountRequestsPage() {
  const [statusFilter, setStatusFilter] = useState<"PENDING" | "APPROVED" | "REJECTED" | "ALL">(
    "PENDING"
  );
  const [requests, setRequests] = useState<AccountOpeningRequestItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [processingId, setProcessingId] = useState<number | null>(null);

  // Reject modal state (Issue 1: mandatory rejection reason)
  const [rejectingItem, setRejectingItem] = useState<AccountOpeningRequestItem | null>(null);
  const [rejectReason, setRejectReason] = useState("");

  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");

  const loadRequests = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const list = await apiFetch<AccountOpeningRequestItem[]>(
        `/api/v1/account-requests?status=${statusFilter}`
      );
      setRequests(list);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Không thể tải danh sách yêu cầu mở tài khoản");
    } finally {
      setLoading(false);
    }
  }, [statusFilter]);

  useEffect(() => {
    loadRequests();
  }, [loadRequests]);

  async function handleApprove(item: AccountOpeningRequestItem) {
    setMsg("");
    setError("");
    setProcessingId(item.id);
    try {
      const res = await apiFetch<AccountOpeningRequestItem>(
        `/api/v1/account-requests/${item.id}/approve`,
        { method: "POST" }
      );
      setMsg(
        `Đã phê duyệt yêu cầu #${res.id} của ${res.fullName}! Số tài khoản mới cấp: ${res.createdAccountNumber}`
      );
      await loadRequests();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Phê duyệt thất bại");
    } finally {
      setProcessingId(null);
    }
  }

  async function handleRejectSubmit(e: React.FormEvent) {
    e.preventDefault();
    if (!rejectingItem || !rejectReason.trim()) return;
    setMsg("");
    setError("");
    setProcessingId(rejectingItem.id);
    try {
      await apiFetch<AccountOpeningRequestItem>(
        `/api/v1/account-requests/${rejectingItem.id}/reject`,
        {
          method: "POST",
          body: JSON.stringify({ reason: rejectReason.trim() }),
        }
      );
      setMsg(`Đã từ chối yêu cầu #${rejectingItem.id} của ${rejectingItem.fullName}`);
      setRejectingItem(null);
      setRejectReason("");
      await loadRequests();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Từ chối thất bại");
    } finally {
      setProcessingId(null);
    }
  }

  return (
    <AppShell requireAdmin>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">
            Phê duyệt Yêu cầu Mở Tài khoản
          </h1>
          <p className="mt-1 text-sm text-slate-500">
            Trang chuyên biệt xét duyệt yêu cầu mở tài khoản • Lưu vết người duyệt & thời gian duyệt
          </p>
        </div>

        <div className="flex rounded-xl bg-white border border-slate-200 p-1 shadow-xs">
          {(
            [
              { key: "PENDING", label: "Đang chờ duyệt" },
              { key: "APPROVED", label: "Đã duyệt" },
              { key: "REJECTED", label: "Đã từ chối" },
              { key: "ALL", label: "Tất cả" },
            ] as const
          ).map((tab) => (
            <button
              key={tab.key}
              onClick={() => setStatusFilter(tab.key)}
              className={`rounded-lg px-3.5 py-1.5 text-xs font-semibold transition ${
                statusFilter === tab.key
                  ? "bg-blue-600 text-white"
                  : "text-slate-600 hover:bg-slate-100"
              }`}
            >
              {tab.label}
            </button>
          ))}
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

      <div className="mt-6 overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
        <table className="w-full text-left text-sm">
          <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
            <tr>
              <th className="px-4 py-3">Mã YC</th>
              <th className="px-4 py-3">Thông tin Người đăng ký (Hồ sơ Gốc)</th>
              <th className="px-4 py-3">Loại Tài khoản</th>
              <th className="px-4 py-3">Ngày gửi</th>
              <th className="px-4 py-3">Trạng thái & Người duyệt</th>
              <th className="px-4 py-3 text-right">Quyết định</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {loading ? (
              <tr>
                <td colSpan={6} className="px-4 py-8 text-center text-slate-500">
                  Đang tải danh sách yêu cầu...
                </td>
              </tr>
            ) : requests.length === 0 ? (
              <tr>
                <td colSpan={6} className="px-4 py-10 text-center text-slate-500">
                  Không có yêu cầu mở tài khoản nào ở mục này.
                </td>
              </tr>
            ) : (
              requests.map((item) => (
                <tr key={item.id} className="hover:bg-slate-50">
                  <td className="px-4 py-3 font-mono text-xs font-bold text-slate-700">
                    #{item.id}
                  </td>
                  <td className="px-4 py-3">
                    <div className="font-bold text-slate-900">{item.fullName}</div>
                    <div className="text-xs text-slate-600">
                      {item.customerCode && (
                        <span className="font-mono font-semibold text-blue-700 mr-2">
                          {item.customerCode}
                        </span>
                      )}
                      {item.nationalId && <span>CCCD: {item.nationalId}</span>}
                    </div>
                    <div className="text-xs text-slate-500">
                      {[item.phone, item.email].filter(Boolean).join(" • ")}
                    </div>
                  </td>
                  <td className="px-4 py-3">
                    <span className="rounded-md bg-blue-100 px-2.5 py-0.5 text-xs font-bold text-blue-800">
                      {item.requestedAccountType}
                    </span>
                  </td>
                  <td className="px-4 py-3 text-xs text-slate-600">
                    {formatDateTime(item.requestedAt)}
                  </td>
                  <td className="px-4 py-3 text-xs">
                    <span
                      className={`inline-block rounded-full px-2.5 py-0.5 font-bold ${
                        item.status === "PENDING"
                          ? "bg-amber-100 text-amber-800"
                          : item.status === "APPROVED"
                          ? "bg-emerald-100 text-emerald-800"
                          : "bg-red-100 text-red-800"
                      }`}
                    >
                      {item.status}
                    </span>
                    {item.reviewedByUsername && (
                      <div className="mt-1 text-slate-600">
                        Bởi <strong>@{item.reviewedByUsername}</strong> •{" "}
                        {formatDateTime(item.reviewedAt)}
                      </div>
                    )}
                    {item.createdAccountNumber && (
                      <div className="mt-0.5 font-mono font-bold text-emerald-700">
                        STK cấp: {item.createdAccountNumber}
                      </div>
                    )}
                    {item.rejectionReason && (
                      <div className="mt-0.5 text-red-700 font-medium">
                        Lý do: {item.rejectionReason}
                      </div>
                    )}
                  </td>
                  <td className="px-4 py-3 text-right space-x-2">
                    {item.status === "PENDING" ? (
                      <>
                        <button
                          disabled={processingId === item.id}
                          onClick={() => handleApprove(item)}
                          className="rounded-lg bg-emerald-600 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50"
                        >
                          {processingId === item.id ? "Đang xử lý..." : "✓ Duyệt mở TK"}
                        </button>
                        <button
                          disabled={processingId === item.id}
                          onClick={() => {
                            setRejectingItem(item);
                            setRejectReason("");
                          }}
                          className="rounded-lg border border-red-300 bg-red-50 px-3 py-1.5 text-xs font-semibold text-red-700 hover:bg-red-100 disabled:opacity-50"
                        >
                          ✕ Từ chối
                        </button>
                      </>
                    ) : (
                      <span className="text-xs text-slate-400">Đã xử lý</span>
                    )}
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {/* Reject Reason Modal */}
      {rejectingItem && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form
            onSubmit={handleRejectSubmit}
            className="w-full max-w-md rounded-2xl bg-white p-6 shadow-2xl space-y-4"
          >
            <h3 className="text-lg font-bold text-slate-900">
              Từ chối Yêu cầu #{rejectingItem.id} ({rejectingItem.fullName})
            </h3>
            <p className="text-xs text-slate-500">
              Vui lòng ghi rõ lý do từ chối để khách hàng được thông báo và bổ sung hồ sơ nếu cần.
            </p>
            <div>
              <label className="block text-xs font-semibold text-slate-600">
                Lý do từ chối (Bắt buộc) *
              </label>
              <textarea
                rows={3}
                required
                value={rejectReason}
                onChange={(e) => setRejectReason(e.target.value)}
                placeholder="Ví dụ: Thông tin địa chỉ trên hồ sơ chưa đầy đủ..."
                className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
              />
            </div>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setRejectingItem(null)}
                className="rounded-xl border px-4 py-2 text-sm"
              >
                Hủy
              </button>
              <button
                type="submit"
                disabled={!rejectReason.trim()}
                className="rounded-xl bg-red-600 px-4 py-2 text-sm font-semibold text-white disabled:opacity-50"
              >
                Xác nhận Từ chối
              </button>
            </div>
          </form>
        </div>
      )}
    </AppShell>
  );
}
