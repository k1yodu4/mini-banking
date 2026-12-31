"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import { apiFetch } from "@/lib/api";

interface MobileTopUpOrder {
  id: string;
  orderCode: string;
  sourceAccountNumber: string;
  sourceAccountName: string;
  phoneNumber: string;
  carrier: string;
  faceValue: number;
  discountRate: number;
  payableAmount: number;
  status: string;
  refunded: boolean;
  claimedBy?: string;
  completedBy?: string;
  carrierRefCode?: string;
  failureReason?: string;
  createdAt: string;
}

function fmtVnd(n?: number | null) {
  if (n == null) return "0";
  return new Intl.NumberFormat("vi-VN").format(Math.round(Number(n)));
}

export default function AdminMobileTopUpsPage() {
  const [orders, setOrders] = useState<MobileTopUpOrder[]>([]);
  const [filter, setFilter] = useState("ALL");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const loadOrders = useCallback(async () => {
    try {
      const data = await apiFetch<MobileTopUpOrder[]>(`/api/v1/mobile-topups/admin/orders?status=${filter}`);
      setOrders(data || []);
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể tải danh sách đơn nạp thẻ");
    }
  }, [filter]);

  useEffect(() => {
    loadOrders();
  }, [loadOrders]);

  async function claimOrder(orderCode: string) {
    setError("");
    setNotice("");
    try {
      await apiFetch(`/api/v1/mobile-topups/admin/orders/${orderCode}/claim`, { method: "POST" });
      setNotice(`Đã nhận đơn ${orderCode}.`);
      await loadOrders();
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể nhận đơn");
    }
  }

  async function completeOrder(orderCode: string) {
    const carrierRefCode = window.prompt(`Nhập mã giao dịch nhà mạng để hoàn thành đơn ${orderCode}:`, "");
    if (!carrierRefCode || !carrierRefCode.trim()) return;
    setError("");
    setNotice("");
    try {
      await apiFetch(`/api/v1/mobile-topups/admin/orders/${orderCode}/complete`, {
        method: "POST",
        body: JSON.stringify({ carrierRefCode: carrierRefCode.trim() }),
      });
      setNotice(`Đã hoàn thành đơn ${orderCode}.`);
      await loadOrders();
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể hoàn thành đơn");
    }
  }

  async function rejectOrder(orderCode: string) {
    const reason = window.prompt(`Nhập lý do từ chối đơn ${orderCode} (bắt buộc - sẽ tự hoàn tiền cho khách):`, "");
    if (!reason || !reason.trim()) return;
    setError("");
    setNotice("");
    try {
      await apiFetch(`/api/v1/mobile-topups/admin/orders/${orderCode}/reject`, {
        method: "POST",
        body: JSON.stringify({ reason: reason.trim() }),
      });
      setNotice(`Đã từ chối đơn ${orderCode} và tự động hoàn tiền cho khách.`);
      await loadOrders();
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể từ chối đơn");
    }
  }

  return (
    <AppShell requireAdmin>
      <div className="mx-auto max-w-7xl space-y-6">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-2xl font-bold text-slate-900">Xử lý Đơn Nạp thẻ Điện thoại</h1>
            <p className="text-sm text-slate-500">
              Luồng khóa đơn an toàn: <strong>PENDING → Nhận đơn (PROCESSING) → Hoàn thành (SUCCESS) / Từ chối &amp; Hoàn tiền (FAILED)</strong>
            </p>
          </div>
          <div className="flex gap-2">
            <select
              value={filter}
              onChange={(e) => setFilter(e.target.value)}
              className="rounded-xl border border-slate-300 bg-white px-3 py-2 text-sm"
            >
              <option value="ALL">Tất cả</option>
              <option value="PENDING">PENDING (Chờ nhận)</option>
              <option value="PROCESSING">PROCESSING (Đang xử lý)</option>
              <option value="SUCCESS">SUCCESS (Thành công)</option>
              <option value="FAILED">FAILED (Từ chối / Hoàn tiền)</option>
              <option value="CANCELLED">CANCELLED (Khách hủy)</option>
            </select>
            <button
              type="button"
              onClick={loadOrders}
              className="rounded-xl border border-slate-300 bg-white px-3 py-2 text-sm hover:bg-slate-50"
            >
              Làm mới
            </button>
          </div>
        </div>

        {error && <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>}
        {notice && <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</div>}

        <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-sm overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead>
              <tr className="border-b border-slate-200 text-xs uppercase text-slate-500">
                <th className="py-2 pr-3">Mã đơn</th>
                <th className="py-2 pr-3">Tài khoản khách</th>
                <th className="py-2 pr-3">SĐT nạp / Nhà mạng</th>
                <th className="py-2 pr-3 text-right">Số tiền nạp / Đã thu</th>
                <th className="py-2 pr-3">Trạng thái</th>
                <th className="py-2 pr-3">Xử lý</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {orders.length === 0 ? (
                <tr>
                  <td colSpan={6} className="py-8 text-center text-slate-400">Không có đơn nạp thẻ nào.</td>
                </tr>
              ) : (
                orders.map((o) => (
                  <tr key={o.id}>
                    <td className="py-3 pr-3 font-mono text-xs font-semibold">{o.orderCode}</td>
                    <td className="py-3 pr-3">
                      <div className="font-mono font-semibold">{o.sourceAccountNumber}</div>
                      <div className="text-xs text-slate-500">{o.sourceAccountName}</div>
                    </td>
                    <td className="py-3 pr-3">
                      <div className="font-mono font-bold text-blue-700">{o.phoneNumber}</div>
                      <div className="text-xs text-slate-500">{o.carrier}</div>
                    </td>
                    <td className="py-3 pr-3 text-right">
                      <div className="font-bold">{fmtVnd(o.faceValue)} đ</div>
                      <div className="text-xs text-emerald-700">Thu: {fmtVnd(o.payableAmount)} đ</div>
                    </td>
                    <td className="py-3 pr-3 text-xs">
                      <div className="font-semibold">{o.status}</div>
                      {o.claimedBy && <div className="text-slate-500">Nhận: {o.claimedBy}</div>}
                      {o.carrierRefCode && <div className="font-mono text-emerald-700">Ref: {o.carrierRefCode}</div>}
                      {o.failureReason && <div className="text-red-600">{o.failureReason}</div>}
                      {o.refunded && <div className="text-emerald-700 font-semibold">Đã hoàn tiền</div>}
                    </td>
                    <td className="py-3 pr-3">
                      {o.status === "PENDING" && (
                        <div className="flex gap-2">
                          <button
                            type="button"
                            onClick={() => claimOrder(o.orderCode)}
                            className="rounded-lg bg-blue-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-blue-700"
                          >
                            Nhận đơn
                          </button>
                          <button
                            type="button"
                            onClick={() => rejectOrder(o.orderCode)}
                            className="rounded-lg bg-red-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-red-700"
                          >
                            Từ chối
                          </button>
                        </div>
                      )}
                      {o.status === "PROCESSING" && (
                        <div className="flex gap-2">
                          <button
                            type="button"
                            onClick={() => completeOrder(o.orderCode)}
                            className="rounded-lg bg-emerald-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-emerald-700"
                          >
                            Hoàn thành
                          </button>
                          <button
                            type="button"
                            onClick={() => rejectOrder(o.orderCode)}
                            className="rounded-lg bg-red-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-red-700"
                          >
                            Từ chối
                          </button>
                        </div>
                      )}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>
    </AppShell>
  );
}
