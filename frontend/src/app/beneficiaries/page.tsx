"use client";

import React, { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import AppShell from "@/components/AppShell";
import { apiFetch } from "@/lib/api";
import {
  Beneficiary,
  deleteBeneficiary,
  loadBeneficiaries,
  updateBeneficiaryNickname,
  upsertBeneficiary,
} from "@/lib/beneficiaries";

export default function BeneficiariesPage() {
  const router = useRouter();
  const [list, setList] = useState<Beneficiary[]>([]);
  const [keyword, setKeyword] = useState("");

  // Edit nickname modal
  const [editing, setEditing] = useState<Beneficiary | null>(null);
  const [editNickname, setEditNickname] = useState("");

  // Add new modal
  const [showAdd, setShowAdd] = useState(false);
  const [newAccNum, setNewAccNum] = useState("");
  const [newNickname, setNewNickname] = useState("");
  const [lookupName, setLookupName] = useState("");
  const [addError, setAddError] = useState("");
  const [msg, setMsg] = useState("");

  useEffect(() => {
    setList(loadBeneficiaries());
  }, []);

  const filtered = list.filter((b) => {
    const q = keyword.trim().toLowerCase();
    if (!q) return true;
    return (
      b.accountName.toLowerCase().includes(q) ||
      b.accountNumber.toLowerCase().includes(q) ||
      b.nickname.toLowerCase().includes(q)
    );
  });

  async function handleLookupNew(num: string) {
    setLookupName("");
    setAddError("");
    const clean = num.trim();
    if (clean.length < 6) return;
    try {
      const info = await apiFetch<{
        accountName: string;
        status: string;
        accountType: string;
      }>(`/api/v1/accounts/lookup?accountNumber=${encodeURIComponent(clean)}`);
      if (info.accountType !== "PAYMENT") {
        setAddError("Số tài khoản này không phải Tài khoản Thanh toán.");
      } else {
        setLookupName(info.accountName);
        if (!newNickname.trim()) {
          setNewNickname(`${clean}/${info.accountName}`);
        }
      }
    } catch {
      setAddError("Không tìm thấy số tài khoản trên hệ thống.");
    }
  }

  function handleAddSubmit(e: React.FormEvent) {
    e.preventDefault();
    setAddError("");
    if (!lookupName) {
      setAddError("Vui lòng nhập số tài khoản hợp lệ trước khi lưu.");
      return;
    }
    const updated = upsertBeneficiary(newAccNum, lookupName, newNickname);
    setList(updated);
    setShowAdd(false);
    setNewAccNum("");
    setNewNickname("");
    setLookupName("");
    setMsg("Đã thêm người thụ hưởng mới vào danh sách!");
  }

  function handleEditSubmit(e: React.FormEvent) {
    e.preventDefault();
    if (!editing) return;
    const updated = updateBeneficiaryNickname(editing.id, editNickname);
    setList(updated);
    setEditing(null);
    setMsg("Đã cập nhật tên gợi nhớ!");
  }

  function handleDelete(b: Beneficiary) {
    if (!confirm(`Xóa người thụ hưởng "${b.accountName}" (${b.accountNumber}) khỏi danh sách?`)) {
      return;
    }
    setList(deleteBeneficiary(b.id));
    setMsg(`Đã xóa ${b.accountName} khỏi danh sách thụ hưởng.`);
  }

  return (
    <AppShell>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <h1 className="text-2xl font-bold text-slate-900">Danh sách thụ hưởng</h1>

        <div className="flex flex-wrap items-center gap-3">
          <div className="relative">
            <span className="pointer-events-none absolute inset-y-0 left-3 flex items-center text-slate-400">
              <svg className="h-4 w-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                <path strokeLinecap="round" strokeLinejoin="round" d="M21 21l-4.35-4.35M17 11a6 6 0 11-12 0 6 6 0 0112 0z" />
              </svg>
            </span>
            <input
              type="text"
              value={keyword}
              onChange={(e) => setKeyword(e.target.value)}
              placeholder="Tìm kiếm người thụ hưởng đã lưu"
              className="w-72 rounded-xl border border-slate-200 bg-white py-2.5 pl-9 pr-3.5 text-sm shadow-xs focus:border-blue-500 focus:outline-none"
            />
          </div>

          <button
            type="button"
            onClick={() => {
              setAddError("");
              setLookupName("");
              setNewAccNum("");
              setNewNickname("");
              setShowAdd(true);
            }}
            className="rounded-xl bg-blue-600 px-4 py-2.5 text-sm font-semibold text-white shadow-xs hover:bg-blue-700"
          >
            + Thêm người thụ hưởng
          </button>
        </div>
      </div>

      {msg && (
        <div className="mt-4 rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
          {msg}
        </div>
      )}

      <div className="mt-6 overflow-x-auto rounded-2xl border border-slate-200 bg-white shadow-xs">
        <table className="w-full text-left text-sm">
          <thead className="border-b border-slate-200 bg-slate-50 text-xs font-bold uppercase text-slate-700">
            <tr>
              <th className="px-4 py-3.5 w-14">STT</th>
              <th className="px-4 py-3.5">Chủ tài khoản</th>
              <th className="px-4 py-3.5">Số tài khoản</th>
              <th className="px-4 py-3.5">Tên ngân hàng</th>
              <th className="px-4 py-3.5">Tên gợi nhớ</th>
              <th className="px-4 py-3.5 text-center w-36">Hành động</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {filtered.length === 0 ? (
              <tr>
                <td colSpan={6} className="px-4 py-10 text-center text-slate-500">
                  {list.length === 0
                    ? "Chưa có người thụ hưởng nào được lưu. Bạn có thể thêm tại đây hoặc tích chọn \"Lưu người thụ hưởng\" khi chuyển tiền."
                    : "Không tìm thấy người thụ hưởng phù hợp."}
                </td>
              </tr>
            ) : (
              filtered.map((b, idx) => (
                <tr key={b.id} className="hover:bg-slate-50">
                  <td className="px-4 py-3.5 text-slate-600">{idx + 1}</td>
                  <td className="px-4 py-3.5 font-semibold text-slate-900">{b.accountName}</td>
                  <td className="px-4 py-3.5 font-mono text-slate-800">{b.accountNumber}</td>
                  <td className="px-4 py-3.5">
                    <div className="flex items-center gap-2.5">
                      <span className="flex h-7 w-7 items-center justify-center rounded-md border border-slate-200 bg-blue-50 text-[10px] font-bold text-blue-700">
                        MB
                      </span>
                      <span className="text-slate-700">{b.bankName}</span>
                    </div>
                  </td>
                  <td className="px-4 py-3.5 text-slate-700">{b.nickname}</td>
                  <td className="px-4 py-3.5">
                    <div className="flex items-center justify-center gap-3">
                      <button
                        type="button"
                        onClick={() => router.push(`/transfer?to=${encodeURIComponent(b.accountNumber)}`)}
                        title="Chuyển tiền nhanh"
                        className="rounded-lg p-1.5 text-blue-700 hover:bg-blue-50"
                      >
                        <svg className="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                          <path strokeLinecap="round" strokeLinejoin="round" d="M7 16V4m0 0L3 8m4-4l4 4m6 4v12m0 0l4-4m-4 4l-4-4" />
                        </svg>
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          setEditing(b);
                          setEditNickname(b.nickname);
                        }}
                        title="Sửa tên gợi nhớ"
                        className="rounded-lg p-1.5 text-blue-700 hover:bg-blue-50"
                      >
                        <svg className="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                          <path strokeLinecap="round" strokeLinejoin="round" d="M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z" />
                        </svg>
                      </button>
                      <button
                        type="button"
                        onClick={() => handleDelete(b)}
                        title="Xóa người thụ hưởng"
                        className="rounded-lg p-1.5 text-red-600 hover:bg-red-50"
                      >
                        <svg className="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                          <path strokeLinecap="round" strokeLinejoin="round" d="M10 14l2-2m0 0l2-2m-2 2l-2-2m2 2l2 2m7-2a9 9 0 11-18 0 9 9 0 0118 0z" />
                        </svg>
                      </button>
                    </div>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {/* Add Beneficiary Modal */}
      {showAdd && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form
            onSubmit={handleAddSubmit}
            className="w-full max-w-md rounded-2xl bg-white p-6 shadow-2xl space-y-4"
          >
            <h3 className="text-lg font-bold text-slate-900">Thêm người thụ hưởng</h3>
            <div>
              <label className="block text-xs font-semibold text-slate-600">
                Số tài khoản *
              </label>
              <input
                type="text"
                required
                value={newAccNum}
                onChange={(e) => setNewAccNum(e.target.value)}
                onBlur={(e) => handleLookupNew(e.target.value)}
                placeholder="Nhập số tài khoản nội bộ"
                className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 font-mono text-sm"
              />
              {lookupName && (
                <div className="mt-1.5 text-xs font-semibold text-emerald-700">
                  ✓ Chủ tài khoản: {lookupName}
                </div>
              )}
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600">
                Tên gợi nhớ (Tùy chọn)
              </label>
              <input
                type="text"
                value={newNickname}
                onChange={(e) => setNewNickname(e.target.value)}
                placeholder="Ví dụ: Anh Bình, Tiền nhà..."
                className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
              />
            </div>
            {addError && (
              <div className="rounded-xl bg-red-50 border border-red-200 px-3 py-2 text-xs text-red-700">
                {addError}
              </div>
            )}
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setShowAdd(false)}
                className="rounded-xl border px-4 py-2 text-sm"
              >
                Hủy
              </button>
              <button
                type="submit"
                disabled={!lookupName}
                className="rounded-xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white disabled:opacity-50"
              >
                Lưu người thụ hưởng
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Edit Nickname Modal */}
      {editing && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form
            onSubmit={handleEditSubmit}
            className="w-full max-w-md rounded-2xl bg-white p-6 shadow-2xl space-y-4"
          >
            <h3 className="text-lg font-bold text-slate-900">Sửa tên gợi nhớ</h3>
            <div className="text-xs text-slate-500">
              {editing.accountName} — <code className="font-mono">{editing.accountNumber}</code>
            </div>
            <input
              type="text"
              required
              value={editNickname}
              onChange={(e) => setEditNickname(e.target.value)}
              className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
            />
            <div className="flex justify-end gap-2">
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
