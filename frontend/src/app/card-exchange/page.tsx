"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import { apiFetch } from "@/lib/api";

interface AccountDto {
  id: number;
  accountNumber: string;
  accountName: string;
  accountType: string;
  status: string;
  balance: number;
}

interface CardExchangeOrder {
  id: string;
  requestId: string;
  destinationAccountNumber: string;
  telco: string;
  serial: string;
  code: string;
  declaredValue: number;
  realValue?: number;
  receivedAmount?: number;
  nappayStatus: number;
  statusLabel: string;
  credited: boolean;
  message?: string;
  createdAt: string;
}

const TELCOS = ["VIETTEL", "VINAPHONE", "MOBIFONE", "VNMOBI", "ZING", "GARENA", "VCOIN", "SCOIN"];
const AMOUNTS = [10000, 20000, 30000, 50000, 100000, 200000, 300000, 500000, 1000000];

const STATUS_STYLE: Record<string, string> = {
  SUCCESS: "bg-emerald-100 text-emerald-800 border-emerald-200",
  WRONG_VALUE: "bg-amber-100 text-amber-800 border-amber-200",
  PENDING: "bg-blue-100 text-blue-800 border-blue-200",
  FAILED: "bg-red-100 text-red-800 border-red-200",
};

function fmtVnd(n?: number | null) {
  if (n == null) return "0";
  return new Intl.NumberFormat("vi-VN").format(Math.round(Number(n)));
}

export default function CardExchangePage() {
  const [accounts, setAccounts] = useState<AccountDto[]>([]);
  const [orders, setOrders] = useState<CardExchangeOrder[]>([]);
  const [accountNumber, setAccountNumber] = useState("");
  const [telco, setTelco] = useState("VIETTEL");
  const [amount, setAmount] = useState(100000);
  const [serial, setSerial] = useState("");
  const [code, setCode] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const loadAll = useCallback(async () => {
    try {
      const [accRes, ordRes] = await Promise.all([
        apiFetch<AccountDto[]>("/api/v1/accounts"),
        apiFetch<CardExchangeOrder[]>("/api/v1/card-exchange/my"),
      ]);
      const active = (accRes || []).filter((a) => a.accountType === "PAYMENT" && a.status === "ACTIVE");
      setAccounts(active);
      if (active.length > 0) setAccountNumber((prev) => prev || active[0].accountNumber);
      setOrders(ordRes || []);
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể tải dữ liệu đổi thẻ");
    }
  }, []);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    setNotice("");
    if (!serial.trim() || !code.trim()) {
      setError("Vui lòng nhập đầy đủ số seri và mã thẻ.");
      return;
    }
    setLoading(true);
    try {
      const res = await apiFetch<CardExchangeOrder>("/api/v1/card-exchange", {
        method: "POST",
        body: JSON.stringify({ accountNumber, telco, amount, serial: serial.trim(), code: code.trim() }),
      });
      if (res.statusLabel === "SUCCESS" || res.statusLabel === "WRONG_VALUE") {
        setNotice(`Đổi thẻ thành công! Đã cộng ${fmtVnd(res.receivedAmount)} đ vào ví.`);
      } else if (res.statusLabel === "PENDING") {
        setNotice(`Thẻ đang được Nappay xử lý (mã ${res.requestId}). Vui lòng chờ callback hoặc bấm Kiểm tra.`);
      } else {
        setError(`Đổi thẻ thất bại: ${res.message || "Thẻ sai hoặc bảo trì"}`);
      }
      setSerial("");
      setCode("");
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Gửi thẻ thất bại");
    } finally {
      setLoading(false);
    }
  }

  async function handleCheck(requestId: string) {
    setError("");
    setNotice("");
    try {
      const res = await apiFetch<CardExchangeOrder>(`/api/v1/card-exchange/${requestId}/check`, { method: "POST" });
      setNotice(`Trạng thái ${requestId}: ${res.statusLabel} (${res.message || ""})`);
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Kiểm tra thẻ thất bại");
    }
  }

  return (
    <AppShell>
      <div className="mx-auto max-w-6xl space-y-6">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Đổi thẻ cào thành tiền ví</h1>
          <p className="text-sm text-slate-500">
            Tích hợp Nappay.vn Charging v2. Khai sai mệnh giá sẽ bị trừ thêm phí phạt theo biểu phí.
          </p>
        </div>

        {error && <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>}
        {notice && <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</div>}

        <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
          <form onSubmit={handleSubmit} className="lg:col-span-5 space-y-4 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
            <h2 className="text-base font-bold text-slate-900">Gửi thẻ cào</h2>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Tài khoản nhận tiền</label>
              <select value={accountNumber} onChange={(e) => setAccountNumber(e.target.value)} className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm">
                {accounts.map((a) => (
                  <option key={a.id} value={a.accountNumber}>{a.accountNumber} — {a.accountName} ({fmtVnd(a.balance)} đ)</option>
                ))}
              </select>
            </div>

            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="mb-1 block text-xs font-semibold text-slate-600">Nhà mạng / Loại thẻ</label>
                <select value={telco} onChange={(e) => setTelco(e.target.value)} className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm">
                  {TELCOS.map((t) => <option key={t} value={t}>{t}</option>)}
                </select>
              </div>
              <div>
                <label className="mb-1 block text-xs font-semibold text-slate-600">Mệnh giá khai báo</label>
                <select value={amount} onChange={(e) => setAmount(Number(e.target.value))} className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm">
                  {AMOUNTS.map((v) => <option key={v} value={v}>{fmtVnd(v)} đ</option>)}
                </select>
              </div>
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Số seri</label>
              <input value={serial} onChange={(e) => setSerial(e.target.value)} placeholder="Nhập số seri thẻ..." className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm font-mono" />
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Mã thẻ (PIN)</label>
              <input value={code} onChange={(e) => setCode(e.target.value)} placeholder="Nhập mã nạp thẻ..." className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm font-mono" />
            </div>

            <button type="submit" disabled={loading || accounts.length === 0} className="w-full rounded-xl bg-blue-600 py-3 text-sm font-bold text-white hover:bg-blue-700 disabled:opacity-50">
              {loading ? "Đang gửi thẻ..." : "Gửi đổi thẻ cào"}
            </button>
          </form>

          <div className="lg:col-span-7 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm overflow-x-auto">
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-base font-bold text-slate-900">Lịch sử đổi thẻ</h2>
              <button type="button" onClick={loadAll} className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs hover:bg-slate-50">Làm mới</button>
            </div>
            <table className="w-full text-left text-sm">
              <thead>
                <tr className="border-b border-slate-200 text-xs uppercase text-slate-500">
                  <th className="py-2 pr-3">Mã YC</th>
                  <th className="py-2 pr-3">Thẻ / Seri</th>
                  <th className="py-2 pr-3 text-right">Khai / Thực nhận</th>
                  <th className="py-2 pr-3">Trạng thái</th>
                  <th className="py-2 pr-3">Thao tác</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {orders.length === 0 ? (
                  <tr><td colSpan={5} className="py-8 text-center text-slate-400">Chưa có giao dịch đổi thẻ nào.</td></tr>
                ) : orders.map((o) => (
                  <tr key={o.id}>
                    <td className="py-3 pr-3 font-mono text-xs font-semibold">{o.requestId}</td>
                    <td className="py-3 pr-3 text-xs">
                      <div className="font-semibold">{o.telco}</div>
                      <div className="font-mono text-slate-500">{o.serial}</div>
                    </td>
                    <td className="py-3 pr-3 text-right text-xs">
                      <div>{fmtVnd(o.declaredValue)} đ</div>
                      <div className="font-semibold text-emerald-700">Nhận: {fmtVnd(o.receivedAmount)} đ</div>
                    </td>
                    <td className="py-3 pr-3">
                      <span className={`inline-block rounded-full border px-2 py-0.5 text-xs font-semibold ${STATUS_STYLE[o.statusLabel] || "bg-slate-100 text-slate-700"}`}>
                        {o.statusLabel}
                      </span>
                    </td>
                    <td className="py-3 pr-3">
                      {o.statusLabel === "PENDING" ? (
                        <button type="button" onClick={() => handleCheck(o.requestId)} className="text-xs font-semibold text-blue-600 hover:underline">Kiểm tra</button>
                      ) : <span className="text-xs text-slate-400">-</span>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </AppShell>
  );
}
