"use client";

import React, { useCallback, useEffect, useState } from "react";
import AppShell from "@/components/AppShell";
import { AuditLogItem, PageResponse, apiFetch, formatDateTime } from "@/lib/api";

export default function AdminAuditLogsPage() {
  const [logsPage, setLogsPage] = useState<PageResponse<AuditLogItem> | null>(null);
  const [page, setPage] = useState(0);
  const [actor, setActor] = useState("");
  const [role, setRole] = useState("");
  const [targetEntity, setTargetEntity] = useState("");
  const [keyword, setKeyword] = useState("");
  const [selected, setSelected] = useState<AuditLogItem | null>(null);
  const [error, setError] = useState("");

  const searchLogs = useCallback(
    async (targetPage = 0) => {
      setError("");
      try {
        const params = new URLSearchParams({
          page: String(targetPage),
          size: "20",
        });
        if (actor.trim()) params.set("actor", actor.trim());
        if (role) params.set("role", role);
        if (targetEntity) params.set("targetEntity", targetEntity);
        if (keyword.trim()) params.set("keyword", keyword.trim());

        const res = await apiFetch<PageResponse<AuditLogItem>>(
          `/api/v1/audit-logs?${params.toString()}`
        );
        setLogsPage(res);
        setPage(targetPage);
      } catch (err: unknown) {
        setError(err instanceof Error ? err.message : "Lỗi tải Audit Log");
      }
    },
    [actor, role, targetEntity, keyword]
  );

  useEffect(() => {
    searchLogs(0);
  }, [searchLogs]);

  function prettyJson(raw?: string) {
    if (!raw) return "null";
    try {
      return JSON.stringify(JSON.parse(raw), null, 2);
    } catch {
      return raw;
    }
  }

  return (
    <AppShell requireAdmin>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Nhật ký Truy vết Hệ thống (Audit Log)</h1>
          <p className="mt-1 text-sm text-slate-500">
            Theo dõi Actor, Role, Timestamp, IP Address, Action, Target Entity và Old Value / New Value (FR-18, FR-19, NFR 2.7)
          </p>
        </div>
        <button
          onClick={() => searchLogs(page)}
          className="rounded-xl border border-slate-300 bg-white px-4 py-2 text-sm font-semibold hover:bg-slate-50"
        >
          ↻ Làm mới
        </button>
      </div>

      {/* Filters */}
      <div className="mt-5 grid grid-cols-1 gap-3 rounded-2xl border border-slate-200 bg-white p-4 sm:grid-cols-4">
        <input
          type="text"
          value={actor}
          onChange={(e) => setActor(e.target.value)}
          placeholder="Người thực hiện (Actor)..."
          className="rounded-xl border border-slate-300 px-3 py-2 text-sm"
        />
        <select
          value={role}
          onChange={(e) => setRole(e.target.value)}
          className="rounded-xl border border-slate-300 px-3 py-2 text-sm"
        >
          <option value="">Tất cả Vai trò (Role)</option>
          <option value="CUSTOMER">CUSTOMER</option>
          <option value="ADMIN">ADMIN</option>
          <option value="SYSTEM">SYSTEM</option>
        </select>
        <select
          value={targetEntity}
          onChange={(e) => setTargetEntity(e.target.value)}
          className="rounded-xl border border-slate-300 px-3 py-2 text-sm"
        >
          <option value="">Tất cả Đối tượng (Entity)</option>
          <option value="USER">USER</option>
          <option value="CUSTOMER">CUSTOMER</option>
          <option value="ACCOUNT">ACCOUNT</option>
          <option value="TRANSACTION">TRANSACTION</option>
          <option value="SAVING_DEPOSIT">SAVING_DEPOSIT</option>
        </select>
        <input
          type="text"
          value={keyword}
          onChange={(e) => setKeyword(e.target.value)}
          placeholder="Từ khóa hành động / mô tả..."
          className="rounded-xl border border-slate-300 px-3 py-2 text-sm"
        />
      </div>

      {error && (
        <div className="mt-4 rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">
          {error}
        </div>
      )}

      <div className="mt-5 overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
        <table className="w-full text-left text-sm">
          <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500">
            <tr>
              <th className="px-4 py-3">Thời gian</th>
              <th className="px-4 py-3">Actor / Role</th>
              <th className="px-4 py-3">IP Address</th>
              <th className="px-4 py-3">Hành động (Action)</th>
              <th className="px-4 py-3">Đối tượng</th>
              <th className="px-4 py-3">Mô tả</th>
              <th className="px-4 py-3 text-right">Chi tiết</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {!logsPage || logsPage.content.length === 0 ? (
              <tr>
                <td colSpan={7} className="px-4 py-8 text-center text-slate-500">
                  Chưa có bản ghi Audit Log nào.
                </td>
              </tr>
            ) : (
              logsPage.content.map((item) => (
                <tr key={item.id} className="hover:bg-slate-50">
                  <td className="px-4 py-3 text-xs text-slate-500 whitespace-nowrap">
                    {formatDateTime(item.timestamp)}
                  </td>
                  <td className="px-4 py-3">
                    <div className="font-semibold text-slate-900">{item.actor}</div>
                    <div className="text-[11px] text-slate-500">{item.role}</div>
                  </td>
                  <td className="px-4 py-3 font-mono text-xs text-slate-600">
                    {item.ipAddress || "—"}
                  </td>
                  <td className="px-4 py-3">
                    <span
                      className={`rounded px-2 py-0.5 font-mono text-xs font-bold ${
                        item.status === "FAILURE"
                          ? "bg-red-100 text-red-800"
                          : "bg-blue-100 text-blue-800"
                      }`}
                    >
                      {item.action}
                    </span>
                  </td>
                  <td className="px-4 py-3 text-xs">
                    <span className="font-bold">{item.targetEntity}</span>
                    {item.targetId && (
                      <div className="font-mono text-[11px] text-slate-500 truncate max-w-[140px]">
                        {item.targetId}
                      </div>
                    )}
                  </td>
                  <td className="px-4 py-3 text-xs text-slate-700">{item.description || "—"}</td>
                  <td className="px-4 py-3 text-right">
                    <button
                      onClick={() => setSelected(item)}
                      className="text-xs font-semibold text-blue-600 hover:underline"
                    >
                      Old / New
                    </button>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>

        {logsPage && logsPage.totalPages > 1 && (
          <div className="flex items-center justify-between border-t border-slate-200 px-4 py-3 text-xs text-slate-600">
            <span>
              Trang {page + 1} / {logsPage.totalPages} ({logsPage.totalElements} bản ghi)
            </span>
            <div className="flex gap-2">
              <button
                disabled={page === 0}
                onClick={() => searchLogs(page - 1)}
                className="rounded border px-3 py-1 disabled:opacity-40"
              >
                Trước
              </button>
              <button
                disabled={page + 1 >= logsPage.totalPages}
                onClick={() => searchLogs(page + 1)}
                className="rounded border px-3 py-1 disabled:opacity-40"
              >
                Sau
              </button>
            </div>
          </div>
        )}
      </div>

      {/* Diff Modal */}
      {selected && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <div className="w-full max-w-3xl rounded-2xl bg-white p-6 shadow-2xl max-h-[90vh] overflow-y-auto">
            <div className="flex items-center justify-between border-b pb-3">
              <div>
                <h3 className="text-lg font-bold text-slate-900">{selected.action}</h3>
                <p className="text-xs text-slate-500">
                  Actor: {selected.actor} ({selected.role}) • IP: {selected.ipAddress} •{" "}
                  {formatDateTime(selected.timestamp)}
                </p>
              </div>
              <button onClick={() => setSelected(null)} className="text-slate-400 hover:text-slate-700">
                ✕
              </button>
            </div>

            <div className="mt-4 grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div>
                <div className="text-xs font-bold uppercase text-amber-700 mb-1">
                  Giá trị trước thay đổi (Old Value)
                </div>
                <pre className="rounded-xl bg-slate-900 p-3 text-xs text-amber-200 overflow-x-auto">
                  {prettyJson(selected.oldValue)}
                </pre>
              </div>
              <div>
                <div className="text-xs font-bold uppercase text-emerald-700 mb-1">
                  Giá trị sau thay đổi (New Value)
                </div>
                <pre className="rounded-xl bg-slate-900 p-3 text-xs text-emerald-200 overflow-x-auto">
                  {prettyJson(selected.newValue)}
                </pre>
              </div>
            </div>

            <div className="mt-5 flex justify-end">
              <button
                onClick={() => setSelected(null)}
                className="rounded-xl bg-slate-900 px-5 py-2 text-sm font-semibold text-white"
              >
                Đóng
              </button>
            </div>
          </div>
        </div>
      )}
    </AppShell>
  );
}
