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

interface MobileTopUpConfig {
  discountRate: number;
  allowedDenominations: number[];
  carriers: string[];
}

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
  carrierRefCode?: string;
  failureReason?: string;
  createdAt: string;
}

const STATUS_BADGE: Record<string, { label: string; cls: string }> = {
  PENDING: { label: "Chờ admin nhận đơn", cls: "bg-amber-100 text-amber-800 border-amber-200" },
  PROCESSING: { label: "Đang xử lý nạp", cls: "bg-blue-100 text-blue-800 border-blue-200" },
  SUCCESS: { label: "Đã nạp thành công", cls: "bg-emerald-100 text-emerald-800 border-emerald-200" },
  FAILED: { label: "Thất bại (Đã hoàn tiền)", cls: "bg-red-100 text-red-800 border-red-200" },
  CANCELLED: { label: "Đã hủy (Đã hoàn tiền)", cls: "bg-slate-200 text-slate-700 border-slate-300" },
};

function detectCarrier(phone: string): string {
  const p = phone.trim();
  if (/^(086|096|097|098|032|033|034|035|036|037|038|039)/.test(p)) return "Viettel";
  if (/^(088|091|094|083|084|085|081|082)/.test(p)) return "Vinaphone";
  if (/^(089|090|093|070|079|077|076|078)/.test(p)) return "MobiFone";
  if (/^(092|056|058)/.test(p)) return "Vietnamobile";
  if (/^(099|059)/.test(p)) return "Gmobile";
  return "";
}

function fmtVnd(n?: number | null) {
  if (n == null) return "0";
  return new Intl.NumberFormat("vi-VN").format(Math.round(Number(n)));
}

export default function MobileTopUpPage() {
  const [accounts, setAccounts] = useState<AccountDto[]>([]);
  const [config, setConfig] = useState<MobileTopUpConfig | null>(null);
  const [orders, setOrders] = useState<MobileTopUpOrder[]>([]);

  const [selectedAccount, setSelectedAccount] = useState("");
  const [phoneNumber, setPhoneNumber] = useState("");
  const [confirmPhone, setConfirmPhone] = useState("");
  const [carrier, setCarrier] = useState("Viettel");
  const [faceValue, setFaceValue] = useState<number>(50000);
  const [confirmedCheck, setConfirmedCheck] = useState(false);

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const loadAll = useCallback(async () => {
    try {
      const [accRes, cfgRes, ordRes] = await Promise.all([
        apiFetch<AccountDto[]>("/api/v1/accounts"),
        apiFetch<MobileTopUpConfig>("/api/v1/mobile-topups/config"),
        apiFetch<MobileTopUpOrder[]>("/api/v1/mobile-topups/my"),
      ]);
      const paymentAccs = (accRes || []).filter(
        (a) => a.accountType === "PAYMENT" && a.status === "ACTIVE"
      );
      setAccounts(paymentAccs);
      if (paymentAccs.length > 0) {
        setSelectedAccount((prev) => prev || paymentAccs[0].accountNumber);
      }
      setConfig(cfgRes);
      setOrders(ordRes || []);
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể tải dữ liệu nạp thẻ");
    }
  }, []);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  function handlePhoneChange(val: string) {
    const digits = val.replace(/\D/g, "").slice(0, 10);
    setPhoneNumber(digits);
    const suggested = detectCarrier(digits);
    if (suggested) setCarrier(suggested);
  }

  const discountRate = config?.discountRate ?? 0;
  const payablePreview = Math.round(faceValue * (1 - discountRate));

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    setNotice("");

    if (!/^0\d{9}$/.test(phoneNumber)) {
      setError("Số điện thoại không hợp lệ (phải gồm 10 chữ số, bắt đầu bằng 0).");
      return;
    }
    if (phoneNumber !== confirmPhone) {
      setError("Số điện thoại xác nhận lại không khớp.");
      return;
    }
    if (!confirmedCheck) {
      setError("Vui lòng tích xác nhận đã kiểm tra kỹ số điện thoại và nhà mạng.");
      return;
    }

    setLoading(true);
    try {
      const idemKey = `MCT-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
      const res = await apiFetch<MobileTopUpOrder>("/api/v1/mobile-topups", {
        method: "POST",
        headers: { "Idempotency-Key": idemKey },
        body: JSON.stringify({
          accountNumber: selectedAccount,
          phoneNumber,
          confirmPhoneNumber: confirmPhone,
          carrier,
          faceValue,
        }),
      });
      if (res.status === "SUCCESS") {
        setNotice(`Nạp thẻ thành công cho số ${res.phoneNumber}! Mã GD nhà mạng: ${res.carrierRefCode || "-"}`);
      } else {
        setError(`Nạp thẻ thất bại (đã tự động hoàn tiền): ${res.failureReason || "Lỗi nhà cung cấp"}`);
      }
      setPhoneNumber("");
      setConfirmPhone("");
      setConfirmedCheck(false);
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Thanh toán thất bại");
    } finally {
      setLoading(false);
    }
  }

  async function handleCancel(orderCode: string) {
    if (!window.confirm(`Bạn chắc chắn muốn hủy đơn ${orderCode} và nhận hoàn tiền?`)) return;
    setError("");
    setNotice("");
    try {
      await apiFetch(`/api/v1/mobile-topups/${orderCode}/cancel`, { method: "POST" });
      setNotice(`Đã hủy đơn ${orderCode} và hoàn tiền vào ví.`);
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Không thể hủy đơn");
    }
  }

  return (
    <AppShell>
      <div className="mx-auto max-w-6xl space-y-6">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Nạp thẻ điện thoại</h1>
          <p className="text-sm text-slate-500">
            Giảm ngay <strong>{Math.round(discountRate * 100)}%</strong> cho mọi mệnh giá. Tự động gợi ý nhà mạng và cho phép đổi nếu chuyển mạng giữ số.
          </p>
        </div>

        {error && <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>}
        {notice && <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</div>}

        <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
          <form onSubmit={handleSubmit} className="lg:col-span-5 space-y-4 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
            <h2 className="text-base font-bold text-slate-900">Thông tin nạp thẻ</h2>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Tài khoản thanh toán</label>
              <select
                value={selectedAccount}
                onChange={(e) => setSelectedAccount(e.target.value)}
                className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm"
              >
                {accounts.map((a) => (
                  <option key={a.id} value={a.accountNumber}>
                    {a.accountNumber} — {a.accountName} ({fmtVnd(a.balance)} đ)
                  </option>
                ))}
              </select>
            </div>

            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="mb-1 block text-xs font-semibold text-slate-600">Số điện thoại</label>
                <input
                  type="tel"
                  value={phoneNumber}
                  onChange={(e) => handlePhoneChange(e.target.value)}
                  placeholder="09xxxxxxxx"
                  className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm font-mono"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs font-semibold text-slate-600">Nhập lại SĐT xác nhận</label>
                <input
                  type="tel"
                  value={confirmPhone}
                  onChange={(e) => setConfirmPhone(e.target.value.replace(/\D/g, "").slice(0, 10))}
                  placeholder="09xxxxxxxx"
                  className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm font-mono"
                />
              </div>
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">
                Nhà mạng <span className="font-normal text-slate-400">(có thể đổi nếu chuyển mạng giữ số)</span>
              </label>
              <select
                value={carrier}
                onChange={(e) => setCarrier(e.target.value)}
                className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm"
              >
                {(config?.carriers || ["Viettel", "Vinaphone", "MobiFone", "Vietnamobile", "Gmobile"]).map((c) => (
                  <option key={c} value={c}>{c}</option>
                ))}
              </select>
            </div>

            <div>
              <label className="mb-2 block text-xs font-semibold text-slate-600">Chọn mệnh giá</label>
              <div className="grid grid-cols-3 gap-2">
                {(config?.allowedDenominations || [10000, 20000, 50000, 100000, 200000, 500000]).map((val) => {
                  const active = faceValue === val;
                  const price = Math.round(val * (1 - discountRate));
                  return (
                    <button
                      key={val}
                      type="button"
                      onClick={() => setFaceValue(val)}
                      className={`rounded-xl border p-2 text-center transition ${
                        active ? "border-blue-600 bg-blue-50 text-blue-900" : "border-slate-200 hover:border-blue-300"
                      }`}
                    >
                      <div className="text-sm font-bold">{fmtVnd(val)} đ</div>
                      <div className="text-[11px] font-semibold text-emerald-600">Trả: {fmtVnd(price)} đ</div>
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="rounded-xl bg-slate-50 border border-slate-200 p-3 text-sm flex items-center justify-between">
              <span className="text-slate-600">Số tiền thanh toán (-{Math.round(discountRate * 100)}%):</span>
              <span className="text-lg font-bold text-blue-700">{fmtVnd(payablePreview)} VND</span>
            </div>

            <label className="flex items-start gap-2 text-xs text-slate-600">
              <input
                type="checkbox"
                checked={confirmedCheck}
                onChange={(e) => setConfirmedCheck(e.target.checked)}
                className="mt-0.5"
              />
              <span>
                Tôi xác nhận số điện thoại <strong>{phoneNumber || "..."}</strong> ({carrier}) là chính xác. Giao dịch nạp nhầm số rất khó thu hồi.
              </span>
            </label>

            <button
              type="submit"
              disabled={loading || accounts.length === 0}
              className="w-full rounded-xl bg-blue-600 py-3 text-sm font-bold text-white shadow hover:bg-blue-700 disabled:opacity-50"
            >
              {loading ? "Đang thanh toán..." : `Thanh toán ${fmtVnd(payablePreview)} VND`}
            </button>
          </form>

          <div className="lg:col-span-7 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-base font-bold text-slate-900">Lịch sử nạp thẻ</h2>
              <button
                type="button"
                onClick={loadAll}
                className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs font-medium text-slate-600 hover:bg-slate-50"
              >
                Làm mới
              </button>
            </div>
            <div className="overflow-x-auto">
              <table className="w-full text-left text-sm">
                <thead>
                  <tr className="border-b border-slate-200 text-xs uppercase text-slate-500">
                    <th className="py-2 pr-3">Mã đơn</th>
                    <th className="py-2 pr-3">SĐT / Nhà mạng</th>
                    <th className="py-2 pr-3 text-right">Mệnh giá / Đã trả</th>
                    <th className="py-2 pr-3">Trạng thái</th>
                    <th className="py-2 pr-3">Thao tác</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {orders.length === 0 ? (
                    <tr>
                      <td colSpan={5} className="py-8 text-center text-slate-400">Chưa có đơn nạp thẻ nào.</td>
                    </tr>
                  ) : (
                    orders.map((o) => {
                      const badge = STATUS_BADGE[o.status] || { label: o.status, cls: "bg-slate-100 text-slate-700" };
                      return (
                        <tr key={o.id}>
                          <td className="py-3 pr-3 font-mono text-xs font-semibold">{o.orderCode}</td>
                          <td className="py-3 pr-3">
                            <div className="font-mono font-semibold">{o.phoneNumber}</div>
                            <div className="text-xs text-slate-500">{o.carrier}</div>
                          </td>
                          <td className="py-3 pr-3 text-right">
                            <div className="font-semibold">{fmtVnd(o.faceValue)} đ</div>
                            <div className="text-xs text-emerald-700">Trả: {fmtVnd(o.payableAmount)} đ</div>
                          </td>
                          <td className="py-3 pr-3">
                            <span className={`inline-block rounded-full border px-2 py-0.5 text-xs font-semibold ${badge.cls}`}>
                              {badge.label}
                            </span>
                            {o.carrierRefCode && (
                              <div className="mt-0.5 font-mono text-[11px] text-slate-500">Ref: {o.carrierRefCode}</div>
                            )}
                            {o.failureReason && (
                              <div className="mt-0.5 text-[11px] text-red-600">{o.failureReason}</div>
                            )}
                          </td>
                          <td className="py-3 pr-3">
                            {o.status === "PENDING" ? (
                              <button
                                type="button"
                                onClick={() => handleCancel(o.orderCode)}
                                className="rounded-lg border border-red-200 px-2.5 py-1 text-xs font-semibold text-red-600 hover:bg-red-50"
                              >
                                Hủy đơn
                              </button>
                            ) : (
                              <span className="text-xs text-slate-400">-</span>
                            )}
                          </td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      </div>
    </AppShell>
  );
}
