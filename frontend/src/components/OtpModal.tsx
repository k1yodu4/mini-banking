"use client";

import React, { useState } from "react";
import Link from "next/link";
import { apiFetch } from "@/lib/api";

interface OtpModalProps {
  open: boolean;
  scope: "TRANSFER" | "SAVING_SETTLE";
  title?: string;
  subtitle?: string;
  onClose: () => void;
  onVerified: (stepUpToken: string) => Promise<void> | void;
}

export default function OtpModal({
  open,
  scope,
  title = "Xác thực giao dịch 2 lớp (TOTP dùng 1 lần)",
  subtitle = "Nhập mã 6 chữ số từ ứng dụng Google Authenticator (mỗi mã chỉ dùng được đúng 1 lần) hoặc nhập 1 Mã dự phòng (XXXX-XXXX).",
  onClose,
  onVerified,
}: OtpModalProps) {
  const [useBackup, setUseBackup] = useState(false);
  const [otpCode, setOtpCode] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  if (!open) return null;

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    const clean = otpCode.trim();
    if (!useBackup && !/^\d{6}$/.test(clean)) {
      setError("Vui lòng nhập đúng 6 chữ số TOTP từ ứng dụng.");
      return;
    }
    if (useBackup && clean.replace(/[-\s]/g, "").length !== 8) {
      setError("Mã dự phòng phải gồm 8 ký tự (ví dụ: ABCD-2345).");
      return;
    }

    setLoading(true);
    try {
      const res = await apiFetch<{ stepUpToken: string }>("/api/v1/auth/2fa/verify-transaction", {
        method: "POST",
        body: JSON.stringify({ otpCode: clean, scope }),
      });
      await onVerified(res.stepUpToken);
      setOtpCode("");
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Xác thực OTP thất bại");
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-xs">
      <div className="w-full max-w-md rounded-2xl bg-white p-6 shadow-2xl border border-slate-200">
        <div className="flex items-center justify-between">
          <h3 className="text-lg font-bold text-slate-900">{title}</h3>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-600"
          >
            ✕
          </button>
        </div>
        <p className="mt-2 text-sm text-slate-600">{subtitle}</p>

        <form onSubmit={handleSubmit} className="mt-5 space-y-4">
          <div>
            <div className="flex items-center justify-between">
              <label className="block text-xs font-semibold uppercase tracking-wider text-slate-500">
                {useBackup ? "Mã dự phòng (Backup Code)" : "Mã TOTP 6 số (Google Authenticator)"}
              </label>
              <button
                type="button"
                onClick={() => {
                  setUseBackup(!useBackup);
                  setOtpCode("");
                  setError("");
                }}
                className="text-xs font-semibold text-blue-600 hover:underline"
              >
                {useBackup ? "Dùng mã 6 số TOTP" : "Mất điện thoại? Dùng Mã dự phòng"}
              </button>
            </div>
            <input
              type="text"
              maxLength={useBackup ? 9 : 6}
              autoFocus
              value={otpCode}
              onChange={(e) =>
                setOtpCode(
                  useBackup
                    ? e.target.value.toUpperCase().replace(/[^A-Z0-9-]/g, "")
                    : e.target.value.replace(/\D/g, "")
                )
              }
              placeholder={useBackup ? "ABCD-2345" : "000000"}
              className="mt-1.5 w-full rounded-xl border border-slate-300 px-4 py-3 text-center text-2xl font-bold tracking-[0.25em] text-slate-900 focus:border-blue-600 focus:outline-none focus:ring-2 focus:ring-blue-600/20"
            />
          </div>

          {error && (
            <div className="rounded-xl bg-red-50 border border-red-200 px-3.5 py-2.5 text-sm text-red-700 space-y-1">
              <div>{error}</div>
              {error.includes("chưa kích hoạt") && (
                <Link href="/profile" className="block font-bold text-blue-700 underline">
                  → Đi tới trang Hồ sơ & Bảo mật để kích hoạt 2FA ngay
                </Link>
              )}
            </div>
          )}

          <div className="flex justify-end gap-3 pt-2">
            <button
              type="button"
              onClick={onClose}
              disabled={loading}
              className="rounded-xl border border-slate-300 px-4 py-2.5 text-sm font-medium text-slate-700 hover:bg-slate-50"
            >
              Hủy bỏ
            </button>
            <button
              type="submit"
              disabled={loading || (!useBackup && otpCode.length !== 6)}
              className="rounded-xl bg-blue-600 px-5 py-2.5 text-sm font-semibold text-white hover:bg-blue-700 disabled:opacity-50"
            >
              {loading ? "Đang xác thực..." : "Xác nhận giao dịch"}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
