"use client";

import React, { useEffect, useState } from "react";
import QRCode from "qrcode";
import AppShell from "@/components/AppShell";
import {
  CustomerProfile,
  Enable2faResponse,
  OneTimeTotpSetupDto,
  TotpStatusResponse,
  UserDto,
  apiFetch,
  updateStoredUser,
} from "@/lib/api";

export default function ProfileSecurityPage() {
  // KYC State (FR-05 & Issue 4 Master Source of Truth)
  const [nationalId, setNationalId] = useState("");
  const [fullName, setFullName] = useState("");
  const [dateOfBirth, setDateOfBirth] = useState("");
  const [phone, setPhone] = useState("");
  const [email, setEmail] = useState("");
  const [address, setAddress] = useState("");
  const [customerCode, setCustomerCode] = useState("");

  // Password State (FR-02)
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");

  // Issue 10: Strict One-Time TOTP, Backup Codes & Phone-Loss Recovery
  const [totpStatus, setTotpStatus] = useState<TotpStatusResponse | null>(null);
  const [oneTimeSetup, setOneTimeSetup] = useState<OneTimeTotpSetupDto | null>(null);
  const [qrDataUrl, setQrDataUrl] = useState<string>("");
  const [otpCode, setOtpCode] = useState("");
  const [issuedBackupCodes, setIssuedBackupCodes] = useState<string[] | null>(null);

  // Recovery modals
  const [recoveryMode, setRecoveryMode] = useState<"NONE" | "BACKUP" | "ADMIN_RESET">("NONE");
  const [recoveryPassword, setRecoveryPassword] = useState("");
  const [recoveryBackupCode, setRecoveryBackupCode] = useState("");

  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");

  useEffect(() => {
    apiFetch<CustomerProfile | null>("/api/v1/customers/me")
      .then((c) => {
        if (c) {
          setCustomerCode(c.customerCode || "");
          setNationalId(c.nationalId || "");
          setFullName(c.fullName || "");
          setDateOfBirth(c.dateOfBirth || "");
          setPhone(c.phone || "");
          setEmail(c.email || "");
          setAddress(c.address || "");
        }
      })
      .catch(() => { });

    load2faStatus();
  }, []);

  async function load2faStatus() {
    try {
      const st = await apiFetch<TotpStatusResponse>("/api/v1/auth/2fa/status");
      setTotpStatus(st);
    } catch {
      // ignore
    }
  }

  async function handleRevealOneTimeQr() {
    setError("");
    setMsg("");
    try {
      const setup = await apiFetch<OneTimeTotpSetupDto>("/api/v1/auth/2fa/setup", {
        method: "POST",
      });
      setOneTimeSetup(setup);
      const qr = await QRCode.toDataURL(setup.otpAuthUri, { width: 200, margin: 1 });
      setQrDataUrl(qr);
      await load2faStatus();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Không thể lấy mã QR");
    }
  }

  async function handleConfirmEnable2fa(e: React.FormEvent) {
    e.preventDefault();
    setMsg("");
    setError("");
    try {
      const res = await apiFetch<Enable2faResponse>("/api/v1/auth/2fa/enable", {
        method: "POST",
        body: JSON.stringify({ otpCode: otpCode.trim() }),
      });
      updateStoredUser(res.user);
      setIssuedBackupCodes(res.oneTimeBackupCodes);
      setOneTimeSetup(null);
      setQrDataUrl("");
      setOtpCode("");
      setMsg("Đã kích hoạt 2FA TOTP! Khóa Secret đã được khóa vĩnh viễn. Vui lòng lưu 8 Mã dự phòng!");
      await load2faStatus();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Xác thực TOTP thất bại");
    }
  }

  async function handleRecoverWithBackup(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    setMsg("");
    try {
      const setup = await apiFetch<OneTimeTotpSetupDto>("/api/v1/auth/2fa/recover-with-backup", {
        method: "POST",
        body: JSON.stringify({
          password: recoveryPassword,
          backupCode: recoveryBackupCode.trim(),
        }),
      });
      setOneTimeSetup(setup);
      const qr = await QRCode.toDataURL(setup.otpAuthUri, { width: 200, margin: 1 });
      setQrDataUrl(qr);
      setRecoveryMode("NONE");
      setRecoveryPassword("");
      setRecoveryBackupCode("");
      setMsg("Đã tạo khóa TOTP mới (chỉ hiện 1 lần). Hãy quét mã QR và nhập 6 số xác nhận!");
      await load2faStatus();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Khôi phục bằng Mã dự phòng thất bại");
    }
  }

  async function handleRequestAdminReset(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    setMsg("");
    try {
      await apiFetch("/api/v1/auth/2fa/request-reset", {
        method: "POST",
        body: JSON.stringify({ password: recoveryPassword }),
      });
      setRecoveryMode("NONE");
      setRecoveryPassword("");
      setMsg("Đã gửi yêu cầu cấp lại 2FA tới Quản trị viên. Sau khi Admin duyệt, bạn sẽ được quét mã QR mới 1 lần.");
      await load2faStatus();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Gửi yêu cầu thất bại");
    }
  }

  async function handleSaveKyc(e: React.FormEvent) {
    e.preventDefault();
    setMsg("");
    setError("");
    try {
      const saved = await apiFetch<CustomerProfile>("/api/v1/customers/me", {
        method: "PUT",
        body: JSON.stringify({
          nationalId,
          fullName,
          dateOfBirth: dateOfBirth || null,
          phone,
          email,
          address,
        }),
      });
      setCustomerCode(saved.customerCode);
      // Refresh local session user so header reflects master Customer profile immediately (Issue 4)
      const me = await apiFetch<UserDto>("/api/v1/auth/me");
      updateStoredUser(me);
      setMsg(
        "Đã cập nhật Hồ sơ gốc (Master Customer Profile)! Thông tin ở trang Tài khoản và Người dùng đã đồng bộ tức thì."
      );
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Lưu hồ sơ thất bại");
    }
  }

  async function handleChangePassword(e: React.FormEvent) {
    e.preventDefault();
    setMsg("");
    setError("");
    try {
      await apiFetch("/api/v1/auth/change-password", {
        method: "POST",
        body: JSON.stringify({ currentPassword, newPassword }),
      });
      setCurrentPassword("");
      setNewPassword("");
      setMsg("Đổi mật khẩu thành công!");
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Đổi mật khẩu thất bại");
    }
  }

  return (
    <AppShell>
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Hồ sơ Khách hàng & Bảo mật </h1>
        <p className="mt-1 text-sm text-slate-500">
          Nguồn dữ liệu định danh chuẩn & Bảo mật TOTP dùng 1 lần kèm Mã dự phòng
        </p>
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

      <div className="mt-6 grid grid-cols-1 gap-6 lg:grid-cols-2">
        {/* Master KYC Form */}
        <form
          onSubmit={handleSaveKyc}
          className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4"
        >
          <div className="flex items-center justify-between">
            <h2 className="text-base font-bold text-slate-900">
              Hồ sơ Khách hàng Gốc
            </h2>
            {customerCode && (
              <span className="rounded-md bg-blue-100 px-2.5 py-0.5 font-mono text-xs font-bold text-blue-800">
                {customerCode}
              </span>
            )}
          </div>

          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div>
              <label className="block text-xs font-semibold text-slate-600">Số CCCD / CMND *</label>
              <input
                type="text"
                required
                readOnly
                value={nationalId}
                onChange={(e) => setNationalId(e.target.value)}
                placeholder=""
                className="mt-1 w-full rounded-xl border border-slate-300 bg-slate-100 px-3 py-2 text-sm text-slate-600 cursor-not-allowed"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Họ và tên *</label>
              <input
                type="text"
                required
                readOnly
                value={fullName}
                onChange={(e) => setFullName(e.target.value)}
                className="mt-1 w-full rounded-xl border border-slate-300 bg-slate-100 px-3 py-2 text-sm text-slate-600 cursor-not-allowed"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Ngày sinh</label>
              <input
                type="date"
                readOnly
                value={dateOfBirth}
                onChange={(e) => setDateOfBirth(e.target.value)}
                className="mt-1 w-full rounded-xl border border-slate-300 bg-slate-100 px-3 py-2 text-sm text-slate-600 cursor-not-allowed"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Số điện thoại</label>
              <input
                type="text"
                value={phone}
                onChange={(e) => setPhone(e.target.value)}
                placeholder="0901234567"
                className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
              />
            </div>
          </div>

          <div>
            <label className="block text-xs font-semibold text-slate-600">Email</label>
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
            />
          </div>

          <div>
            <label className="block text-xs font-semibold text-slate-600">Địa chỉ thường trú</label>
            <input
              type="text"
              readOnly
              value={address}
              onChange={(e) => setAddress(e.target.value)}
              className="mt-1 w-full rounded-xl border border-slate-300 bg-slate-100 px-3 py-2 text-sm text-slate-600 cursor-not-allowed"
            />
          </div>

          <button
            type="submit"
            className="rounded-xl bg-blue-600 px-5 py-2.5 text-sm font-semibold text-white hover:bg-blue-700"
          >
            Lưu Hồ sơ Gốc
          </button>
        </form>

        {/* Right Column: One-Time 2FA + Recovery + Password */}
        <div className="space-y-6">
          <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
            <div className="flex items-center justify-between">
              <h2 className="text-base font-bold text-slate-900">
                Xác thực 2 lớp TOTP (FR-04 / Issue 10)
              </h2>
              <span
                className={`rounded-full px-2.5 py-0.5 text-xs font-bold ${totpStatus?.totpEnabled
                  ? "bg-emerald-100 text-emerald-800"
                  : "bg-amber-100 text-amber-800"
                  }`}
              >
                {totpStatus?.totpEnabled ? "Đang Bật " : "Chưa kích hoạt"}
              </span>
            </div>

            {/* Case A: Can reveal one-time QR */}
            {totpStatus?.canViewOneTimeSetup && !oneTimeSetup && (
              <div className="rounded-xl bg-blue-50 border border-blue-200 p-4 text-xs text-blue-900 space-y-2">
                <p>
                  Tài khoản của bạn sẵn sàng thiết lập 2FA. Lưu ý:{" "}
                  <strong>Mã QR và Khóa Secret chỉ hiển thị đúng 1 lần duy nhất!</strong>
                </p>
                <button
                  type="button"
                  onClick={handleRevealOneTimeQr}
                  className="rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white hover:bg-blue-700"
                >
                  Hiển thị Mã QR Kích hoạt (1 lần duy nhất)
                </button>
              </div>
            )}

            {/* Case B: One-Time QR currently revealed -> Confirm 6-digit code */}
            {oneTimeSetup && (
              <form onSubmit={handleConfirmEnable2fa} className="space-y-3 rounded-xl border border-amber-300 bg-amber-50/50 p-4">
                <div className="text-xs font-bold text-amber-900">
                  ⚠ Quét mã QR ngay bây giờ! Sau khi rời trang hoặc xác nhận, hệ thống sẽ không bao giờ trả lại khóa Secret nữa.
                </div>
                <div className="flex flex-col sm:flex-row items-center gap-4">
                  {qrDataUrl && (
                    <img
                      src={qrDataUrl}
                      alt="One-time TOTP QR"
                      className="h-36 w-36 rounded-xl border bg-white p-1.5"
                    />
                  )}
                  <div className="text-xs text-slate-700 space-y-2">
                    <div>Khóa Base32 hiển thị 1 lần:</div>
                    <code className="block rounded bg-white border px-2.5 py-1.5 font-mono font-bold text-slate-900">
                      {oneTimeSetup.secret}
                    </code>
                  </div>
                </div>
                <div className="flex gap-2">
                  <input
                    type="text"
                    maxLength={6}
                    required
                    value={otpCode}
                    onChange={(e) => setOtpCode(e.target.value.replace(/\D/g, ""))}
                    placeholder="Nhập 6 số xác nhận"
                    className="flex-1 rounded-xl border border-slate-300 bg-white px-3 py-2 font-mono text-sm"
                  />
                  <button
                    type="submit"
                    className="rounded-xl bg-emerald-600 px-4 py-2 text-xs font-semibold text-white hover:bg-emerald-700"
                  >
                    Xác nhận & Nhận Mã Dự phòng
                  </button>
                </div>
              </form>
            )}

            {/* One-Time Backup Codes Display right after confirming */}
            {issuedBackupCodes && (
              <div className="rounded-xl border border-emerald-300 bg-emerald-50 p-4 space-y-2">
                <div className="text-xs font-bold text-emerald-900">
                  ✓ Lưu lại 8 Mã Dự phòng dưới đây (Mỗi mã chỉ dùng được 1 lần khi mất điện thoại):
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-4 gap-1.5">
                  {issuedBackupCodes.map((c) => (
                    <div
                      key={c}
                      className="rounded bg-white border border-emerald-200 py-1 text-center font-mono text-xs font-bold"
                    >
                      {c}
                    </div>
                  ))}
                </div>
              </div>
            )}

            {/* Case C: Already enabled -> Secret permanently hidden + Backup/Reset options */}
            {totpStatus && !totpStatus.canViewOneTimeSetup && !oneTimeSetup && (
              <div className="rounded-xl bg-slate-50 border border-slate-200 p-4 text-xs text-slate-700 space-y-3">
                <div className="flex items-center justify-between">
                  <span>Khóa Secret TOTP:</span>
                  <span className="font-mono font-bold text-slate-500">•••••••••••••••• (Đã khóa bảo mật)</span>
                </div>
                <div className="flex items-center justify-between">
                  <span>Số Mã dự phòng còn lại:</span>
                  <span className="font-bold text-emerald-700">
                    {totpStatus.remainingBackupCodes} mã dùng 1 lần
                  </span>
                </div>

                {totpStatus.totpResetRequested && (
                  <div className="rounded-lg bg-amber-100 px-3 py-2 font-semibold text-amber-900">
                    ⏳ Đã gửi yêu cầu cấp lại 2FA — Đang chờ Quản trị viên phê duyệt.
                  </div>
                )}

                <div className="flex flex-wrap gap-2 pt-1">
                  <button
                    type="button"
                    onClick={() => setRecoveryMode(recoveryMode === "BACKUP" ? "NONE" : "BACKUP")}
                    className="rounded-lg border border-blue-300 bg-white px-3 py-1.5 font-semibold text-blue-700 hover:bg-blue-50"
                  >
                    Cấp lại QR bằng Mã dự phòng
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      setRecoveryMode(recoveryMode === "ADMIN_RESET" ? "NONE" : "ADMIN_RESET")
                    }
                    className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 font-semibold text-slate-700 hover:bg-slate-100"
                  >
                    Mất điện thoại? Yêu cầu Admin cấp lại
                  </button>
                </div>

                {recoveryMode === "BACKUP" && (
                  <form onSubmit={handleRecoverWithBackup} className="space-y-2 border-t pt-3">
                    <div className="font-bold text-slate-800">
                      Cấp lại khóa 2FA mới bằng Mã dự phòng
                    </div>
                    <input
                      type="password"
                      required
                      value={recoveryPassword}
                      onChange={(e) => setRecoveryPassword(e.target.value)}
                      placeholder="Mật khẩu hiện tại"
                      className="w-full rounded-lg border bg-white px-3 py-1.5"
                    />
                    <input
                      type="text"
                      required
                      value={recoveryBackupCode}
                      onChange={(e) => setRecoveryBackupCode(e.target.value.toUpperCase())}
                      placeholder="Mã dự phòng (XXXX-XXXX)"
                      className="w-full rounded-lg border bg-white px-3 py-1.5 font-mono"
                    />
                    <button
                      type="submit"
                      className="rounded-lg bg-blue-600 px-3 py-1.5 font-semibold text-white"
                    >
                      Xác nhận cấp lại QR mới
                    </button>
                  </form>
                )}

                {recoveryMode === "ADMIN_RESET" && (
                  <form onSubmit={handleRequestAdminReset} className="space-y-2 border-t pt-3">
                    <div className="font-bold text-slate-800">
                      Gửi yêu cầu Quản trị viên reset 2FA (Khi mất cả điện thoại & mã dự phòng)
                    </div>
                    <input
                      type="password"
                      required
                      value={recoveryPassword}
                      onChange={(e) => setRecoveryPassword(e.target.value)}
                      placeholder="Xác nhận mật khẩu đăng nhập"
                      className="w-full rounded-lg border bg-white px-3 py-1.5"
                    />
                    <button
                      type="submit"
                      className="rounded-lg bg-amber-600 px-3 py-1.5 font-semibold text-white"
                    >
                      Gửi yêu cầu tới Admin
                    </button>
                  </form>
                )}
              </div>
            )}
          </div>

          {/* Change Password Card */}
          <form
            onSubmit={handleChangePassword}
            className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3"
          >
            <h2 className="text-base font-bold text-slate-900">Đổi mật khẩu (FR-02)</h2>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Mật khẩu hiện tại</label>
              <input
                type="password"
                required
                value={currentPassword}
                onChange={(e) => setCurrentPassword(e.target.value)}
                className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Mật khẩu mới</label>
              <input
                type="password"
                required
                minLength={6}
                value={newPassword}
                onChange={(e) => setNewPassword(e.target.value)}
                className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
              />
            </div>
            <button
              type="submit"
              className="rounded-xl bg-slate-900 px-4 py-2 text-sm font-semibold text-white hover:bg-slate-800"
            >
              Cập nhật mật khẩu
            </button>
          </form>
        </div>
      </div>
    </AppShell>
  );
}
