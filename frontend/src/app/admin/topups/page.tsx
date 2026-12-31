"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import { apiFetch } from "@/lib/api";

interface TopUpOrder {
  id: string;
  orderCode: string;
  customerEmail?: string;
  destinationAccountNumber: string;
  amount: number;
  receivedAmount?: number;
  status: string;
  paymentReference?: string;
  failureReason?: string;
  reviewedBy?: string;
  reviewNote?: string;
  createdAt: string;
}

interface UnmatchedEvent {
  id: string;
  webhookEventId: string;
  paymentReference?: string;
  transferContent?: string;
  amount: number;
  status: string;
  targetAccountNumber?: string;
  reason?: string;
  reviewedBy?: string;
  reviewNote?: string;
  receivedAt: string;
}

function fmtVnd(n?: number | null) {
  if (n == null) return "0";
  return new Intl.NumberFormat("vi-VN").format(Math.round(Number(n)));
}

export default function AdminTopUpsPage() {
  const [orders, setOrders] = useState<TopUpOrder[]>([]);
  const [unmatched, setUnmatched] = useState<UnmatchedEvent[]>([]);
  const [filter, setFilter] = useState("ALL");
  const [targetAccMap, setTargetAccMap] = useState<Record<string, string>>({});
  const [notice, setNotice] = useState("");
  const [error, setError] = useState("");

  const loadData = useCallback(async () => {
    try {
      const [ord, unm] = await Promise.all([
        apiFetch<TopUpOrder[]>(`/api/v1/topups/admin/orders?status=${filter}`),
        apiFetch<UnmatchedEvent[]>("/api/v1/topups/admin/unmatched"),
      ]);
      setOrders(ord || []);
      setUnmatched(unm || []);
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể tải danh sách nạp tiền");
    }
  }, [filter]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  async function resolveOrder(orderCode: string, action: "CREDIT" | "REFUND") {
    const note = window.prompt(`Nhập ghi chú xử lý (${action}) cho lệnh ${orderCode}:`, "") ?? "";
    setError("");
    setNotice("");
    try {
      await apiFetch(`/api/v1/topups/admin/orders/${orderCode}/resolve`, {
        method: "POST",
        body: JSON.stringify({ action, note }),
      });
      setNotice(`Đã xử lý lệnh ${orderCode}: ${action}`);
      await loadData();
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Xử lý lệnh thất bại");
    }
  }

  async function resolveUnmatched(id: string, action: "CREDIT" | "REFUND") {
    const targetAccountNumber = targetAccMap[id]?.trim() || "";
    if (action === "CREDIT" && !targetAccountNumber) {
      setError("Vui lòng nhập số tài khoản nhận tiền trước khi bấm Cộng ví.");
      return;
    }
    const note = window.prompt(`Nhập ghi chú xử lý (${action}):`, "") ?? "";
    setError("");
    setNotice("");
    try {
      await apiFetch(`/api/v1/topups/admin/unmatched/${id}/resolve`, {
        method: "POST",
        body: JSON.stringify({ action, targetAccountNumber, note }),
      });
      setNotice(`Đã xử lý giao dịch sai nội dung: ${action}`);
      await loadData();
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Xử lý thất bại");
    }
  }

  return (
    <AppShell requireAdmin>
      <div className="mx-auto max-w-7xl space-y-6">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-2xl font-bold text-slate-900">Quản lý & Khớp tay Nạp tiền</h1>
            <p className="text-sm text-slate-500">
              Xử lý ngoại lệ: chuyển sai số tiền (MANUAL_REVIEW), tiền về sau khi hết hạn (LATE_PAYMENT), sai nội dung.
            </p>
          </div>
          <select
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            className="rounded-xl border border-slate-300 bg-white px-3 py-2 text-sm"
          >
            <option value="ALL">Tất cả trạng thái</option>
            <option value="MANUAL_REVIEW">Chờ khớp tay (MANUAL_REVIEW)</option>
            <option value="LATE_PAYMENT">Tiền về sau hạn (LATE_PAYMENT)</option>
            <option value="PENDING_PAYMENT">Chờ thanh toán</option>
            <option value="SUCCESS">Thành công</option>
            <option value="EXPIRED">Hết hạn</option>
            <option value="REFUNDED">Đã hoàn tiền</option>
          </select>
        </div>

        {error && <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>}
        {notice && (
          <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
            {notice}
          </div>
        )}

        {/* Orders Table */}
        <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
          <h2 className="mb-4 text-base font-bold text-slate-900">Danh sách lệnh nạp tiền</h2>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead>
                <tr className="border-b border-slate-200 text-xs uppercase text-slate-500">
                  <th className="py-2 pr-3">Mã lệnh</th>
                  <th className="py-2 pr-3">TK nhận</th>
                  <th className="py-2 pr-3 text-right">Yêu cầu / Thực nhận</th>
                  <th className="py-2 pr-3">Trạng thái</th>
                  <th className="py-2 pr-3">Chi tiết</th>
                  <th className="py-2 pr-3">Thao tác</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {orders.map((o) => (
                  <tr key={o.id}>
                    <td className="py-3 pr-3 font-mono font-semibold">{o.orderCode}</td>
                    <td className="py-3 pr-3 font-mono">{o.destinationAccountNumber}</td>
                    <td className="py-3 pr-3 text-right">
                      <div>{fmtVnd(o.amount)} đ</div>
                      {o.receivedAmount != null && (
                        <div className="text-xs font-semibold text-orange-600">Nhận: {fmtVnd(o.receivedAmount)} đ</div>
                      )}
                    </td>
                    <td className="py-3 pr-3 font-semibold text-xs">{o.status}</td>
                    <td className="py-3 pr-3 text-xs text-slate-500 max-w-xs">{o.failureReason || o.reviewNote || "-"}</td>
                    <td className="py-3 pr-3">
                      {(o.status === "MANUAL_REVIEW" || o.status === "LATE_PAYMENT") ? (
                        <div className="flex gap-2">
                          <button
                            type="button"
                            onClick={() => resolveOrder(o.orderCode, "CREDIT")}
                            className="rounded-lg bg-emerald-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-emerald-700"
                          >
                            Cộng ví
                          </button>
                          <button
                            type="button"
                            onClick={() => resolveOrder(o.orderCode, "REFUND")}
                            className="rounded-lg bg-slate-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-slate-700"
                          >
                            Hoàn tiền
                          </button>
                        </div>
                      ) : (
                        <span className="text-xs text-slate-400">{o.reviewedBy ? `Xử lý: ${o.reviewedBy}` : "-"}</span>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        {/* Unmatched Webhooks Table */}
        <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
          <h2 className="mb-4 text-base font-bold text-slate-900">Hàng chờ Webhook sai nội dung / Không khớp mã lệnh</h2>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead>
                <tr className="border-b border-slate-200 text-xs uppercase text-slate-500">
                  <th className="py-2 pr-3">Event ID</th>
                  <th className="py-2 pr-3">Nội dung nhận được</th>
                  <th className="py-2 pr-3 text-right">Số tiền</th>
                  <th className="py-2 pr-3">Trạng thái</th>
                  <th className="py-2 pr-3">Khớp vào TK</th>
                  <th className="py-2 pr-3">Thao tác</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {unmatched.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="py-6 text-center text-slate-400">
                      Không có giao dịch chờ khớp tay.
                    </td>
                  </tr>
                ) : (
                  unmatched.map((ev) => (
                    <tr key={ev.id}>
                      <td className="py-3 pr-3 font-mono text-xs">{ev.webhookEventId}</td>
                      <td className="py-3 pr-3 text-xs">{ev.transferContent}</td>
                      <td className="py-3 pr-3 text-right font-semibold">{fmtVnd(ev.amount)} đ</td>
                      <td className="py-3 pr-3 text-xs font-semibold">{ev.status}</td>
                      <td className="py-3 pr-3">
                        {ev.status === "PENDING_REVIEW" ? (
                          <input
                            type="text"
                            placeholder="VD: 190200000001"
                            value={targetAccMap[ev.id] || ""}
                            onChange={(e) =>
                              setTargetAccMap((prev) => ({ ...prev, [ev.id]: e.target.value }))
                            }
                            className="w-36 rounded-lg border border-slate-300 px-2 py-1 text-xs"
                          />
                        ) : (
                          <span className="font-mono text-xs">{ev.targetAccountNumber || "-"}</span>
                        )}
                      </td>
                      <td className="py-3 pr-3">
                        {ev.status === "PENDING_REVIEW" ? (
                          <div className="flex gap-2">
                            <button
                              type="button"
                              onClick={() => resolveUnmatched(ev.id, "CREDIT")}
                              className="rounded-lg bg-emerald-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-emerald-700"
                            >
                              Cộng ví
                            </button>
                            <button
                              type="button"
                              onClick={() => resolveUnmatched(ev.id, "REFUND")}
                              className="rounded-lg bg-slate-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-slate-700"
                            >
                              Hoàn tiền
                            </button>
                          </div>
                        ) : (
                          <span className="text-xs text-slate-400">{ev.reviewedBy || "-"}</span>
                        )}
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </AppShell>
  );
}
