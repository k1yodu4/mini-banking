"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import {
  CustomerProfile,
  KycMediaMetadata,
  PageResponse,
  apiFetch,
  fetchProtectedObjectUrl,
} from "@/lib/api";

export default function AdminCustomersPage() {
  const [customers, setCustomers] = useState<CustomerProfile[]>([]);
  const [keyword, setKeyword] = useState("");
  const [editing, setEditing] = useState<CustomerProfile | null>(null);

  // Encrypted eKYC Vault Viewer (Issue 9: AES-256-GCM Admin-only audited decryption)
  const [viewingKycCustomer, setViewingKycCustomer] = useState<CustomerProfile | null>(null);
  const [kycAssets, setKycAssets] = useState<KycMediaMetadata[]>([]);
  const [decryptedUrls, setDecryptedUrls] = useState<Record<string, string>>({});
  const [decrypting, setDecrypting] = useState(false);

  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");

  const loadCustomers = useCallback(async () => {
    try {
      const res = await apiFetch<PageResponse<CustomerProfile>>(
        `/api/v1/customers?keyword=${encodeURIComponent(keyword)}&size=50`
      );
      setCustomers(res.content);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Không thể tải danh sách khách hàng");
    }
  }, [keyword]);

  useEffect(() => {
    loadCustomers();
  }, [loadCustomers]);

  async function handleOpenEncryptedVault(c: CustomerProfile) {
    setViewingKycCustomer(c);
    setKycAssets([]);
    setDecryptedUrls({});
    setDecrypting(true);
    try {
      const meta = await apiFetch<KycMediaMetadata[]>(`/api/v1/customers/${c.id}/kyc-media`);
      setKycAssets(meta);
      const urls: Record<string, string> = {};
      for (const item of meta) {
        urls[item.mediaType] = await fetchProtectedObjectUrl(
          `/api/v1/customers/${c.id}/kyc-media/${item.mediaType}`
        );
      }
      setDecryptedUrls(urls);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Không thể giải mã hồ sơ eKYC");
    } finally {
      setDecrypting(false);
    }
  }

  function closeEncryptedVault() {
    Object.values(decryptedUrls).forEach((u) => URL.revokeObjectURL(u));
    setDecryptedUrls({});
    setViewingKycCustomer(null);
  }

  async function handleSaveEdit(e: React.FormEvent) {
    e.preventDefault();
    if (!editing) return;
    setMsg("");
    setError("");
    try {
      await apiFetch(`/api/v1/customers/${editing.id}`, {
        method: "PUT",
        body: JSON.stringify({
          nationalId: editing.nationalId,
          fullName: editing.fullName,
          dateOfBirth: editing.dateOfBirth || null,
          phone: editing.phone,
          email: editing.email,
          address: editing.address,
        }),
      });
      setEditing(null);
      setMsg(
        "Đã cập nhật Hồ sơ Khách hàng Gốc (`customerId`) — Dữ liệu ở trang Quản lý Tài khoản và Người dùng đã đồng bộ tức thì!"
      );
      await loadCustomers();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Cập nhật thất bại");
    }
  }

  async function handleDeleteCustomer(c: CustomerProfile) {
    if (
      !confirm(
        `Bạn chắc chắn muốn xóa hồ sơ khách hàng "${c.fullName}" (${c.customerCode})? Thao tác này sẽ xóa hồ sơ và dữ liệu eKYC liên quan.`
      )
    ) {
      return;
    }
    setMsg("");
    setError("");
    try {
      await apiFetch(`/api/v1/customers/${c.id}`, { method: "DELETE" });
      setMsg(`Đã xóa hồ sơ khách hàng ${c.fullName} (${c.customerCode}) và ghi nhận Audit Log.`);
      await loadCustomers();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Xóa hồ sơ thất bại");
    }
  }

  return (
    <AppShell requireAdmin>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">
            Hồ sơ Khách hàng Gốc & Kho Định danh eKYC Mã hóa
          </h1>
          <p className="mt-1 text-sm text-slate-500">
            Nguồn dữ liệu gốc (`customerId`) cho toàn hệ thống • Giải mã AES-256-GCM ảnh CCCD & video khuôn mặt có ghi vết Audit (Issues 4 & 9)
          </p>
        </div>
        <input
          type="text"
          value={keyword}
          onChange={(e) => setKeyword(e.target.value)}
          placeholder="Tìm theo tên, CCCD, CIF, SĐT..."
          className="w-72 rounded-xl border border-slate-300 bg-white px-3.5 py-2 text-sm"
        />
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
              <th className="px-4 py-3">Mã CIF</th>
              <th className="px-4 py-3">Họ và tên</th>
              <th className="px-4 py-3">Số CCCD/CMND</th>
              <th className="px-4 py-3">Điện thoại / Email</th>
              <th className="px-4 py-3">eKYC & Face Match</th>
              <th className="px-4 py-3 text-right">Thao tác</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {customers.map((c) => (
              <tr key={c.id} className="hover:bg-slate-50">
                <td className="px-4 py-3 font-mono text-xs font-bold text-blue-700">
                  {c.customerCode}
                </td>
                <td className="px-4 py-3">
                  <div className="font-semibold">{c.fullName}</div>
                  <div className="text-xs text-slate-500">{c.address || ""}</div>
                </td>
                <td className="px-4 py-3 font-mono text-xs">{c.nationalId}</td>
                <td className="px-4 py-3 text-xs">
                  <div>{c.phone || "—"}</div>
                  <div className="text-slate-500">{c.email || ""}</div>
                </td>
                <td className="px-4 py-3 text-xs">
                  {c.faceMatchScore !== undefined && c.faceMatchScore !== null ? (
                    <span className="rounded-full bg-emerald-100 px-2.5 py-0.5 font-bold text-emerald-800">
                      Face Match: {c.faceMatchScore.toFixed(1)}%
                    </span>
                  ) : (
                    <span className="text-slate-400">Hồ sơ khởi tạo sẵn</span>
                  )}
                </td>
                <td className="px-4 py-3 text-right space-x-2">
                  {c.hasEncryptedMedia && (
                    <button
                      onClick={() => handleOpenEncryptedVault(c)}
                      className="rounded-lg bg-slate-900 px-3 py-1 text-xs font-semibold text-white hover:bg-slate-800"
                    >
                      🔒 Giải mã eKYC
                    </button>
                  )}
                  <button
                    onClick={() => setEditing({ ...c })}
                    className="rounded-lg border border-blue-200 bg-blue-50 px-3 py-1 text-xs font-semibold text-blue-700 hover:bg-blue-100"
                  >
                    Chỉnh sửa
                  </button>
                  <button
                    onClick={() => handleDeleteCustomer(c)}
                    className="rounded-lg border border-red-200 bg-red-50 px-3 py-1 text-xs font-semibold text-red-700 hover:bg-red-100"
                  >
                    Xóa
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {/* Encrypted eKYC Media Vault Modal */}
      {viewingKycCustomer && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/70 p-4">
          <div className="w-full max-w-3xl rounded-2xl bg-white p-6 shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <div className="flex items-center justify-between border-b pb-3">
              <div>
                <h3 className="text-lg font-bold text-slate-900">
                  Kho lưu trữ eKYC Mã hóa AES-256-GCM — {viewingKycCustomer.fullName}
                </h3>
                <p className="text-xs text-amber-700 font-medium">
                  Mọi lượt giải mã xem tệp định danh đều được ghi nhận tự động vào Audit Log.
                </p>
              </div>
              <button onClick={closeEncryptedVault} className="text-slate-400 hover:text-slate-700">
                ✕
              </button>
            </div>

            {decrypting ? (
              <div className="py-10 text-center text-sm text-slate-500">
                Đang xác thực quyền ADMIN & giải mã tệp AES-256-GCM...
              </div>
            ) : (
              <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                {decryptedUrls["CCCD_FRONT"] && (
                  <div className="rounded-xl border p-3 space-y-2">
                    <div className="text-xs font-bold text-slate-700">Ảnh Mặt trước CCCD</div>
                    <img
                      src={decryptedUrls["CCCD_FRONT"]}
                      alt="Decrypted CCCD"
                      className="w-full rounded-lg border object-contain"
                    />
                  </div>
                )}
                {decryptedUrls["LIVE_SELFIE"] && (
                  <div className="rounded-xl border p-3 space-y-2">
                    <div className="text-xs font-bold text-slate-700">Ảnh Khuôn mặt Trực tiếp</div>
                    <img
                      src={decryptedUrls["LIVE_SELFIE"]}
                      alt="Decrypted Selfie"
                      className="w-full rounded-lg border object-contain"
                    />
                  </div>
                )}
                {decryptedUrls["LIVENESS_VIDEO"] && (
                  <div className="rounded-xl border p-3 space-y-2">
                    <div className="text-xs font-bold text-slate-700">Video Cử động Liveness</div>
                    <video
                      src={decryptedUrls["LIVENESS_VIDEO"]}
                      controls
                      className="w-full rounded-lg border bg-black"
                    />
                  </div>
                )}
              </div>
            )}

            <div className="rounded-xl bg-slate-50 p-3 text-xs text-slate-600 space-y-1">
              {kycAssets.map((a) => (
                <div key={a.id} className="font-mono">
                  [{a.mediaType}] {a.encryptionAlgorithm} • SHA-256: {a.sha256Checksum.slice(0, 20)}...
                </div>
              ))}
            </div>

            <div className="flex justify-end">
              <button
                onClick={closeEncryptedVault}
                className="rounded-xl bg-slate-900 px-5 py-2 text-sm font-semibold text-white"
              >
                Đóng & Xóa bộ nhớ tạm
              </button>
            </div>
          </div>
        </div>
      )}

      {editing && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form
            onSubmit={handleSaveEdit}
            className="w-full max-w-lg rounded-2xl bg-white p-6 shadow-2xl space-y-3"
          >
            <h3 className="text-lg font-bold text-slate-900">
              Cập nhật Hồ sơ Gốc {editing.customerCode}
            </h3>
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="block text-xs font-semibold text-slate-600">Số CCCD</label>
                <input
                  type="text"
                  required
                  value={editing.nationalId}
                  onChange={(e) => setEditing({ ...editing, nationalId: e.target.value })}
                  className="mt-1 w-full rounded-xl border px-3 py-2 text-sm"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">Họ và tên</label>
                <input
                  type="text"
                  required
                  value={editing.fullName}
                  onChange={(e) => setEditing({ ...editing, fullName: e.target.value })}
                  className="mt-1 w-full rounded-xl border px-3 py-2 text-sm"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">Ngày sinh</label>
                <input
                  type="date"
                  value={editing.dateOfBirth || ""}
                  onChange={(e) => setEditing({ ...editing, dateOfBirth: e.target.value })}
                  className="mt-1 w-full rounded-xl border px-3 py-2 text-sm"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">Số điện thoại</label>
                <input
                  type="text"
                  value={editing.phone || ""}
                  onChange={(e) => setEditing({ ...editing, phone: e.target.value })}
                  className="mt-1 w-full rounded-xl border px-3 py-2 text-sm"
                />
              </div>
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Email</label>
              <input
                type="email"
                value={editing.email || ""}
                onChange={(e) => setEditing({ ...editing, email: e.target.value })}
                className="mt-1 w-full rounded-xl border px-3 py-2 text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">Địa chỉ</label>
              <input
                type="text"
                value={editing.address || ""}
                onChange={(e) => setEditing({ ...editing, address: e.target.value })}
                className="mt-1 w-full rounded-xl border px-3 py-2 text-sm"
              />
            </div>
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setEditing(null)}
                className="rounded-xl border px-4 py-2 text-sm"
              >
                Hủy
              </button>
              <button
                type="submit"
                className="rounded-xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white"
              >
                Lưu thay đổi
              </button>
            </div>
          </form>
        </div>
      )}
    </AppShell>
  );
}
