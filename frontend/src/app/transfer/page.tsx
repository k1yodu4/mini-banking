"use client";

import React, { useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import OtpModal from "@/components/OtpModal";
import TransactionDetailModal from "@/components/TransactionDetailModal";
import {
  Account,
  TransactionDetailResponse,
  apiFetch,
  formatVnd,
  newIdempotencyKey,
} from "@/lib/api";

export default function TransferPage() {
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [sourceAccountId, setSourceAccountId] = useState<number | "">("");
  const [destNumber, setDestNumber] = useState("");
  const [recipientInfo, setRecipientInfo] = useState<{
    accountName: string;
    status: string;
    accountType: string;
  } | null>(null);
  const [lookupError, setLookupError] = useState("");
  const [amount, setAmount] = useState("");
  const [description, setDescription] = useState("");
  const [idempotencyKey, setIdempotencyKey] = useState(() => newIdempotencyKey());
  const [otpOpen, setOtpOpen] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");
  const [receipt, setReceipt] = useState<TransactionDetailResponse | null>(null);

  async function loadAccounts() {
    const list = await apiFetch<Account[]>("/api/v1/accounts");
    const paymentAccs = list.filter((a) => a.accountType === "PAYMENT" && a.status === "ACTIVE");
    setAccounts(paymentAccs);
    if (paymentAccs.length > 0 && sourceAccountId === "") {
      setSourceAccountId(paymentAccs[0].id);
    }
  }

  useEffect(() => {
    loadAccounts().catch(() => {});
  }, []);

  async function handleLookupRecipient(num: string) {
    const clean = num.trim();
    setRecipientInfo(null);
    setLookupError("");
    if (clean.length < 6) return;
    try {
      const info = await apiFetch<{
        accountName: string;
        status: string;
        accountType: string;
      }>(`/api/v1/accounts/lookup?accountNumber=${encodeURIComponent(clean)}`);
      if (info.accountType !== "PAYMENT") {
        setLookupError("Số tài khoản nhận không phải Tài khoản Thanh toán");
      } else if (info.status !== "ACTIVE") {
        setLookupError(`Tài khoản nhận đang ở trạng thái ${info.status}`);
      } else {
        setRecipientInfo(info);
      }
    } catch {
      setLookupError("Không tìm thấy số tài khoản người nhận");
    }
  }

  function handlePreSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    if (!sourceAccountId) {
      setError("Vui lòng chọn tài khoản thanh toán nguồn");
      return;
    }
    const numAmount = Number(amount);
    if (!numAmount || numAmount < 1000) {
      setError("Số tiền chuyển tối thiểu là 1,000 VND");
      return;
    }
    if (!destNumber.trim()) {
      setError("Vui lòng nhập số tài khoản người nhận");
      return;
    }
    setOtpOpen(true);
  }

  async function executeTransfer(stepUpToken: string) {
    setOtpOpen(false);
    setSubmitting(true);
    setError("");
    try {
      const res = await apiFetch<TransactionDetailResponse>("/api/v1/transactions/transfer", {
        method: "POST",
        headers: {
          "Idempotency-Key": idempotencyKey,
          "X-Step-Up-Token": stepUpToken,
        },
        body: JSON.stringify({
          sourceAccountId: Number(sourceAccountId),
          destinationAccountNumber: destNumber.trim(),
          amount: Number(amount),
          description: description.trim() || undefined,
        }),
      });
      setReceipt(res);
      // Generate fresh Idempotency-Key for the next distinct transfer
      setIdempotencyKey(newIdempotencyKey());
      setAmount("");
      setDescription("");
      await loadAccounts();
    } catch (err: unknown) {
      // Keep the same Idempotency-Key on failure so safe network retry is guaranteed!
      setError(err instanceof Error ? err.message : "Chuyển tiền thất bại");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AppShell>
      <div className="max-w-2xl">
        <h1 className="text-2xl font-bold text-slate-900">Chuyển tiền nội bộ</h1>
        <p className="mt-1 text-sm text-slate-500">
          Chuyển khoản tức thời ACID với Pessimistic Locking, Idempotency-Key & OTP 2 lớp (FR-04, FR-10)
        </p>

        <form
          onSubmit={handlePreSubmit}
          className="mt-6 space-y-5 rounded-2xl border border-slate-200 bg-white p-6 shadow-xs"
        >
          <div>
            <label className="block text-xs font-semibold uppercase tracking-wider text-slate-500">
              Tài khoản Thanh toán nguồn
            </label>
            <select
              value={sourceAccountId}
              onChange={(e) => setSourceAccountId(Number(e.target.value))}
              className="mt-1.5 w-full rounded-xl border border-slate-300 px-3.5 py-2.5 text-sm font-medium text-slate-900 focus:border-blue-600 focus:outline-none"
            >
              {accounts.map((acc) => (
                <option key={acc.id} value={acc.id}>
                  {acc.accountNumber} — {acc.accountName} (Số dư: {formatVnd(acc.balance)})
                </option>
              ))}
            </select>
          </div>

          <div>
            <div className="flex items-center justify-between">
              <label className="block text-xs font-semibold uppercase tracking-wider text-slate-500">
                Số tài khoản người nhận
              </label>
              <button
                type="button"
                onClick={() => {
                  setDestNumber("190200000002");
                  handleLookupRecipient("190200000002");
                }}
                className="text-xs font-semibold text-blue-600 hover:underline"
              >
                Điền mẫu TK customer2 (190200000002)
              </button>
            </div>
            <input
              type="text"
              required
              value={destNumber}
              onChange={(e) => setDestNumber(e.target.value)}
              onBlur={(e) => handleLookupRecipient(e.target.value)}
              placeholder="Ví dụ: 190200000002"
              className="mt-1.5 w-full rounded-xl border border-slate-300 px-3.5 py-2.5 font-mono text-sm text-slate-900 focus:border-blue-600 focus:outline-none"
            />
            {recipientInfo && (
              <div className="mt-2 rounded-xl bg-emerald-50 border border-emerald-200 px-3.5 py-2 text-xs font-semibold text-emerald-800">
                ✓ Người thụ hưởng: {recipientInfo.accountName}
              </div>
            )}
            {lookupError && (
              <div className="mt-2 text-xs font-medium text-red-600">{lookupError}</div>
            )}
          </div>

          <div>
            <label className="block text-xs font-semibold uppercase tracking-wider text-slate-500">
              Số tiền chuyển (VND)
            </label>
            <input
              type="number"
              min={1000}
              step="1"
              required
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              placeholder="Nhập số tiền (tối thiểu 1,000)"
              className="mt-1.5 w-full rounded-xl border border-slate-300 px-3.5 py-2.5 text-base font-bold text-slate-900 focus:border-blue-600 focus:outline-none"
            />
            <div className="mt-2 flex flex-wrap gap-2">
              {[100000, 500000, 1000000, 5000000].map((preset) => (
                <button
                  key={preset}
                  type="button"
                  onClick={() => setAmount(String(preset))}
                  className="rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-blue-50 hover:border-blue-300"
                >
                  {formatVnd(preset)}
                </button>
              ))}
            </div>
          </div>

          <div>
            <label className="block text-xs font-semibold uppercase tracking-wider text-slate-500">
              Nội dung chuyển tiền
            </label>
            <input
              type="text"
              maxLength={250}
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="Chuyen tien thanh toan..."
              className="mt-1.5 w-full rounded-xl border border-slate-300 px-3.5 py-2.5 text-sm text-slate-900 focus:border-blue-600 focus:outline-none"
            />
          </div>

          <div className="rounded-xl bg-slate-50 p-3 text-xs text-slate-500 flex items-center justify-between">
            <span>
              Idempotency-Key: <code className="font-mono text-slate-700">{idempotencyKey}</code>
            </span>
            <button
              type="button"
              onClick={() => setIdempotencyKey(newIdempotencyKey())}
              className="font-semibold text-blue-600 hover:underline"
            >
              Đổi mã
            </button>
          </div>

          {error && (
            <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">
              {error}
            </div>
          )}

          <button
            type="submit"
            disabled={submitting || accounts.length === 0}
            className="w-full rounded-xl bg-blue-600 py-3 text-sm font-semibold text-white shadow hover:bg-blue-700 disabled:opacity-50"
          >
            {submitting ? "Đang hạch toán sổ cái..." : "Tiếp tục & Xác thực OTP"}
          </button>
        </form>
      </div>

      <OtpModal
        open={otpOpen}
        scope="TRANSFER"
        onClose={() => setOtpOpen(false)}
        onVerified={executeTransfer}
      />

      <TransactionDetailModal detail={receipt} onClose={() => setReceipt(null)} />
    </AppShell>
  );
}
