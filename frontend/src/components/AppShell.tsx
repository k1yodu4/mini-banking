"use client";

import React, { useEffect, useState } from "react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { UserDto, apiFetch, clearSession, getStoredUser } from "@/lib/api";

interface NavItem {
  href: string;
  label: string;
  badge?: string;
}

const CUSTOMER_NAV: NavItem[] = [
  { href: "/dashboard", label: "Tổng quan & Tài khoản" },
  { href: "/transfer", label: "Chuyển tiền nội bộ" },
  { href: "/savings", label: "Tiết kiệm có kỳ hạn" },
  { href: "/statements", label: "Lịch sử & Xuất Sao kê" },
  { href: "/profile", label: "Hồ sơ KYC & Bảo mật 2FA" },
];

const ADMIN_NAV: NavItem[] = [
  { href: "/admin/account-requests", label: "Duyệt Mở Tài khoản", badge: "QUEUE" },
  { href: "/admin/reconciliation", label: "Đối soát Sổ cái", badge: "ACID" },
  { href: "/admin/accounts", label: "Quản lý Tài khoản & Vốn" },
  { href: "/admin/transactions", label: "Giao dịch & Điều chỉnh" },
  { href: "/admin/customers", label: "Hồ sơ Khách hàng (eKYC)" },
  { href: "/admin/users", label: "Người dùng & Phân quyền" },
  { href: "/admin/audit-logs", label: "Nhật ký Hệ thống (Audit)" },
];

export default function AppShell({
  children,
  requireAdmin = false,
}: {
  children: React.ReactNode;
  requireAdmin?: boolean;
}) {
  const router = useRouter();
  const pathname = usePathname();
  const [user, setUser] = useState<UserDto | null>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    const stored = getStoredUser();
    if (!stored) {
      router.replace("/login");
      return;
    }
    if (requireAdmin && stored.role !== "ADMIN") {
      router.replace("/dashboard");
      return;
    }
    setUser(stored);
    setReady(true);
  }, [router, requireAdmin]);

  async function handleLogout() {
    try {
      const rt = localStorage.getItem("mb_refresh_token");
      await apiFetch("/api/v1/auth/logout", {
        method: "POST",
        body: JSON.stringify({ refreshToken: rt }),
      });
    } catch {
      // ignore network failure on logout
    } finally {
      clearSession();
      router.push("/login");
    }
  }

  if (!ready || !user) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-slate-50 text-slate-500">
        Đang tải phiên làm việc...
      </div>
    );
  }

  return (
    <div className="flex min-h-screen bg-slate-50 text-slate-900">
      {/* Sidebar */}
      <aside className="w-68 shrink-0 border-r border-slate-200 bg-slate-900 text-slate-100 flex flex-col justify-between">
        <div>
          <div className="border-b border-slate-800 px-6 py-5">
            <div className="flex items-center gap-2.5">
              <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-blue-600 font-bold text-white shadow">
                MB
              </div>
              <div>
                <div className="text-base font-bold tracking-tight text-white">Mini-Banking</div>
                <div className="text-[11px] text-slate-400">Double-Entry Core Ledger</div>
              </div>
            </div>
          </div>

          <nav className="p-4 space-y-6">
            {user.role === "ADMIN" && (
              <div>
                <div className="px-3 mb-2 text-[11px] font-bold uppercase tracking-wider text-amber-400">
                  Phân hệ Quản trị (ADMIN)
                </div>
                <div className="space-y-1">
                  {ADMIN_NAV.map((item) => {
                    const active = pathname === item.href;
                    return (
                      <Link
                        key={item.href}
                        href={item.href}
                        className={`flex items-center justify-between rounded-xl px-3 py-2.5 text-sm font-medium transition ${
                          active
                            ? "bg-blue-600 text-white shadow-sm"
                            : "text-slate-300 hover:bg-slate-800 hover:text-white"
                        }`}
                      >
                        <span>{item.label}</span>
                        {item.badge && (
                          <span className="rounded bg-amber-500/20 px-1.5 py-0.5 text-[10px] font-bold text-amber-300">
                            {item.badge}
                          </span>
                        )}
                      </Link>
                    );
                  })}
                </div>
              </div>
            )}

            <div>
              <div className="px-3 mb-2 text-[11px] font-bold uppercase tracking-wider text-slate-400">
                Ngân hàng Số (Customer)
              </div>
              <div className="space-y-1">
                {CUSTOMER_NAV.map((item) => {
                  const active = pathname === item.href;
                  return (
                    <Link
                      key={item.href}
                      href={item.href}
                      className={`block rounded-xl px-3 py-2.5 text-sm font-medium transition ${
                        active
                          ? "bg-blue-600 text-white shadow-sm"
                          : "text-slate-300 hover:bg-slate-800 hover:text-white"
                      }`}
                    >
                      {item.label}
                    </Link>
                  );
                })}
              </div>
            </div>
          </nav>
        </div>

        <div className="border-t border-slate-800 p-4">
          <div className="rounded-xl bg-slate-800/80 p-3">
            <div className="flex items-center justify-between">
              <span className="text-sm font-semibold text-white truncate">
                {user.fullName || user.username}
              </span>
              <span
                className={`rounded px-1.5 py-0.5 text-[10px] font-bold ${
                  user.role === "ADMIN"
                    ? "bg-amber-500/20 text-amber-300"
                    : "bg-emerald-500/20 text-emerald-300"
                }`}
              >
                {user.role}
              </span>
            </div>
            <div className="mt-0.5 text-xs text-slate-400">
              @{user.username} {user.customerCode ? `• ${user.customerCode}` : ""}
            </div>
            <button
              onClick={handleLogout}
              className="mt-3 w-full rounded-lg border border-slate-700 bg-slate-900 py-1.5 text-xs font-semibold text-slate-300 hover:border-red-500/50 hover:bg-red-500/10 hover:text-red-300 transition"
            >
              Đăng xuất
            </button>
          </div>
        </div>
      </aside>

      {/* Main Content */}
      <main className="flex-1 overflow-y-auto">
        <div className="mx-auto max-w-6xl p-6 sm:p-8">{children}</div>
      </main>
    </div>
  );
}
