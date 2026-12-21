"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import { PageResponse, Role, UserDto, apiFetch, formatDateTime } from "@/lib/api";

export default function AdminUsersPage() {
  const [users, setUsers] = useState<UserDto[]>([]);
  const [keyword, setKeyword] = useState("");
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [fullName, setFullName] = useState("");
  const [email, setEmail] = useState("");
  const [role, setRole] = useState<Role>("ADMIN");

  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");

  const loadUsers = useCallback(async () => {
    try {
      const res = await apiFetch<PageResponse<UserDto>>(
        `/api/v1/users?keyword=${encodeURIComponent(keyword)}&size=50`
      );
      setUsers(res.content);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Lỗi tải người dùng");
    }
  }, [keyword]);

  useEffect(() => {
    loadUsers();
  }, [loadUsers]);

  async function handleCreateUser(e: React.FormEvent) {
    e.preventDefault();
    setMsg("");
    setError("");
    try {
      const created = await apiFetch<UserDto>("/api/v1/users", {
        method: "POST",
        body: JSON.stringify({ username, password, fullName, email: email || null, role }),
      });
      setUsername("");
      setPassword("");
      setFullName("");
      setEmail("");
      setMsg(`Đã tạo tài khoản ${created.username} với quyền ${created.role}`);
      await loadUsers();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Tạo tài khoản thất bại");
    }
  }

  async function handleStatus(u: UserDto, status: "ACTIVE" | "LOCKED" | "INACTIVE") {
    setMsg("");
    setError("");
    try {
      await apiFetch(`/api/v1/users/${u.id}/status`, {
        method: "PATCH",
        body: JSON.stringify({ status }),
      });
      setMsg(`Đã đổi trạng thái ${u.username} sang ${status}`);
      await loadUsers();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Cập nhật thất bại");
    }
  }

  async function handleRole(u: UserDto, newRole: Role) {
    setMsg("");
    setError("");
    try {
      await apiFetch(`/api/v1/users/${u.id}/role`, {
        method: "PATCH",
        body: JSON.stringify({ role: newRole }),
      });
      setMsg(`Đã phân quyền ${u.username} thành ${newRole}`);
      await loadUsers();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Phân quyền thất bại");
    }
  }

  async function handleReset2fa(u: UserDto) {
    if (
      !confirm(
        `Phê duyệt cấp lại 2FA cho @${u.username}? Khóa TOTP cũ và mã dự phòng cũ sẽ bị thu hồi, người dùng sẽ được quét mã QR mới đúng 1 lần.`
      )
    ) {
      return;
    }
    setMsg("");
    setError("");
    try {
      await apiFetch(`/api/v1/users/${u.id}/reset-2fa`, { method: "POST" });
      setMsg(`Đã cấp lại 2FA cho @${u.username}!`);
      await loadUsers();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Cấp lại 2FA thất bại");
    }
  }

  async function handleDelete(u: UserDto) {
    if (!confirm(`Bạn có chắc chắn muốn xóa vĩnh viễn tài khoản @${u.username} (${u.fullName})?`)) {
      return;
    }
    setMsg("");
    setError("");
    try {
      await apiFetch(`/api/v1/users/${u.id}`, { method: "DELETE" });
      setMsg(`Đã xóa tài khoản @${u.username}`);
      await loadUsers();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Xóa tài khoản thất bại");
    }
  }

  return (
    <AppShell requireAdmin>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">
            Quản lý Người dùng, Phân quyền & Cấp lại 2FA
          </h1>
          <p className="mt-1 text-sm text-slate-500">
            Thông tin Khách hàng đồng bộ trực tiếp từ Hồ sơ gốc (`customerId`) • Hỗ trợ cấp lại TOTP khi mất điện thoại
          </p>
        </div>
        <input
          type="text"
          value={keyword}
          onChange={(e) => setKeyword(e.target.value)}
          placeholder="Tìm username, họ tên, email..."
          className="w-64 rounded-xl border border-slate-300 bg-white px-3.5 py-2 text-sm"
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

      {/* Create Staff/Admin Form */}
      <form
        onSubmit={handleCreateUser}
        className="mt-6 grid grid-cols-1 gap-3 rounded-2xl border border-slate-200 bg-white p-4 shadow-xs sm:grid-cols-6 items-end"
      >
        <div>
          <label className="block text-xs font-semibold text-slate-600">Username *</label>
          <input
            type="text"
            required
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
          />
        </div>
        <div>
          <label className="block text-xs font-semibold text-slate-600">Mật khẩu *</label>
          <input
            type="password"
            required
            minLength={6}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
          />
        </div>
        <div>
          <label className="block text-xs font-semibold text-slate-600">Họ tên *</label>
          <input
            type="text"
            required
            value={fullName}
            onChange={(e) => setFullName(e.target.value)}
            className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
          />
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
          <label className="block text-xs font-semibold text-slate-600">Vai trò (RBAC)</label>
          <select
            value={role}
            onChange={(e) => setRole(e.target.value as Role)}
            className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
          >
            <option value="ADMIN">ADMIN</option>
            <option value="CUSTOMER">CUSTOMER</option>
          </select>
        </div>
        <button
          type="submit"
          className="rounded-xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white hover:bg-blue-700"
        >
          + Tạo Tài khoản
        </button>
      </form>

      {/* Users Table */}
      <div className="mt-6 overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
        <table className="w-full text-left text-sm">
          <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
            <tr>
              <th className="px-4 py-3">Username</th>
              <th className="px-4 py-3">Thông tin (Đồng bộ Hồ sơ Gốc)</th>
              <th className="px-4 py-3">Vai trò</th>
              <th className="px-4 py-3">Trạng thái & 2FA</th>
              <th className="px-4 py-3">Ngày tạo</th>
              <th className="px-4 py-3 text-right">Thao tác quản trị</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {users.map((u) => (
              <tr key={u.id} className="hover:bg-slate-50">
                <td className="px-4 py-3 font-mono font-bold text-slate-900">{u.username}</td>
                <td className="px-4 py-3">
                  <div className="font-semibold text-slate-900">{u.fullName}</div>
                  <div className="text-xs text-slate-500">
                    {u.customerCode && (
                      <span className="font-mono font-semibold text-blue-700 mr-2">
                        {u.customerCode}
                      </span>
                    )}
                    {[u.nationalId ? `CCCD: ${u.nationalId}` : null, u.phone, u.email]
                      .filter(Boolean)
                      .join(" • ")}
                  </div>
                </td>
                <td className="px-4 py-3">
                  <span
                    className={`rounded px-2 py-0.5 text-xs font-bold ${
                      u.role === "ADMIN"
                        ? "bg-amber-100 text-amber-800"
                        : "bg-blue-100 text-blue-800"
                    }`}
                  >
                    {u.role}
                  </span>
                </td>
                <td className="px-4 py-3 text-xs space-y-1">
                  <div>
                    <span
                      className={`rounded-full px-2 py-0.5 font-bold ${
                        u.status === "ACTIVE"
                          ? "bg-emerald-100 text-emerald-800"
                          : "bg-red-100 text-red-800"
                      }`}
                    >
                      {u.status}
                    </span>
                    <span className="ml-2 text-slate-500">
                      2FA: {u.totpEnabled ? "Bật" : "Chưa bật"}
                    </span>
                  </div>
                  {u.totpResetRequested && (
                    <div className="inline-block rounded bg-amber-100 px-2 py-0.5 font-bold text-amber-900">
                      ⚠ Yêu cầu cấp lại 2FA
                    </div>
                  )}
                </td>
                <td className="px-4 py-3 text-xs text-slate-500">{formatDateTime(u.createdAt)}</td>
                <td className="px-4 py-3 text-right space-x-1.5">
                  {(u.totpEnabled || u.totpResetRequested) && (
                    <button
                      onClick={() => handleReset2fa(u)}
                      className="rounded-lg bg-amber-500 px-2.5 py-1 text-xs font-semibold text-white hover:bg-amber-600"
                    >
                      Cấp lại 2FA
                    </button>
                  )}

                  {u.status === "ACTIVE" ? (
                    <button
                      onClick={() => handleStatus(u, "LOCKED")}
                      className="rounded-lg border border-red-200 bg-red-50 px-2.5 py-1 text-xs font-semibold text-red-700 hover:bg-red-100"
                    >
                      Khóa
                    </button>
                  ) : (
                    <button
                      onClick={() => handleStatus(u, "ACTIVE")}
                      className="rounded-lg border border-emerald-200 bg-emerald-50 px-2.5 py-1 text-xs font-semibold text-emerald-700 hover:bg-emerald-100"
                    >
                      Mở khóa
                    </button>
                  )}

                  <button
                    onClick={() => handleRole(u, u.role === "ADMIN" ? "CUSTOMER" : "ADMIN")}
                    className="rounded-lg border border-slate-300 bg-white px-2.5 py-1 text-xs font-semibold text-slate-700 hover:bg-slate-50"
                  >
                    Đổi sang {u.role === "ADMIN" ? "CUSTOMER" : "ADMIN"}
                  </button>

                  <button
                    onClick={() => handleDelete(u)}
                    className="rounded-lg bg-red-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-red-700"
                  >
                    Xóa
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </AppShell>
  );
}
