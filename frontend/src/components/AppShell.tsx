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
  { href: "/topup", label: "Nạp tiền vào tài khoản" },
  { href: "/mobile-topup", label: "Nạp thẻ điện thoại" },
  { href: "/transfer", label: "Chuyển tiền nội bộ" },
  { href: "/beneficiaries", label: "Danh sách thụ hưởng" },
  { href: "/savings", label: "Tiết kiệm có kỳ hạn" },
  { href: "/statements", label: "Lịch sử & Xuất Sao kê" },
  { href: "/profile", label: "Hồ sơ  & Bảo mật " },
];

const ADMIN_NAV: NavItem[] = [
  { href: "/admin/topups", label: "Duyệt Nạp tiền", badge: "QUEUE" },
  { href: "/admin/mobile-topups", label: "Nạp thẻ điện thoại", badge: "QUEUE" },
  { href: "/admin/accounts", label: "Quản lý Tài khoản & Vốn" },
  { href: "/admin/transactions", label: "Giao dịch & Điều chỉnh" },
  { href: "/admin/customers", label: "Hồ sơ Khách hàng (eKYC)" },
  { href: "/admin/users", label: "Người dùng & Phân quyền" },
  { href: "/admin/audit-logs", label: "Nhật ký Hệ thống (Audit)" },
];

const IDLE_TIMEOUT_MS = 5 * 60 * 1000; // 5 phút không thao tác -> tự động đăng xuất
const IDLE_WARNING_MS = 60 * 1000; // Cảnh báo trước 60 giây
const LAST_ACTIVITY_KEY = "mb_last_activity";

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
  const [showIdleWarning, setShowIdleWarning] = useState(false);
  const [secondsLeft, setSecondsLeft] = useState(60);
  const [openTransferMenu, setOpenTransferMenu] = useState(
    () => pathname === "/transfer" || pathname === "/beneficiaries"
  );
  const [openSavingsMenu, setOpenSavingsMenu] = useState(
    () => pathname === "/savings"
  );

  useEffect(() => {
    let cancelled = false;
    const stored = getStoredUser();
    if (!stored) {
      router.replace("/login");
      return;
    }
    if (requireAdmin && stored.role !== "ADMIN") {
      router.replace("/dashboard");
      return;
    }

    // Check idle timeout immediately on page load/reopen
    const lastActivity = Number(localStorage.getItem(LAST_ACTIVITY_KEY) || "0");
    if (lastActivity > 0 && Date.now() - lastActivity >= IDLE_TIMEOUT_MS) {
      localStorage.removeItem(LAST_ACTIVITY_KEY);
      clearSession();
      router.replace("/login?reason=idle");
      return;
    }

    // Always verify token with backend before showing protected pages
    apiFetch<UserDto>("/api/v1/auth/me")
      .then((me) => {
        if (cancelled) return;
        if (requireAdmin && me.role !== "ADMIN") {
          router.replace("/dashboard");
          return;
        }
        setUser(me);
        setReady(true);
      })
      .catch(() => {
        if (cancelled) return;
        localStorage.removeItem(LAST_ACTIVITY_KEY);
        clearSession();
        router.replace("/login");
      });

    return () => {
      cancelled = true;
    };
  }, [router, requireAdmin]);

  async function performLogout(reason?: string) {
    try {
      const rt = localStorage.getItem("mb_refresh_token");
      await apiFetch("/api/v1/auth/logout", {
        method: "POST",
        body: JSON.stringify({ refreshToken: rt }),
      });
    } catch {
      // ignore network failure on logout
    } finally {
      localStorage.removeItem(LAST_ACTIVITY_KEY);
      clearSession();
      router.push(reason ? `/login?reason=${reason}` : "/login");
    }
  }

  async function handleLogout() {
    await performLogout();
  }

  useEffect(() => {
    if (!ready || !user) return;

    const updateActivity = () => {
      localStorage.setItem(LAST_ACTIVITY_KEY, String(Date.now()));
      setShowIdleWarning(false);
    };

    // Initialize activity timestamp on mount
    if (!localStorage.getItem(LAST_ACTIVITY_KEY)) {
      localStorage.setItem(LAST_ACTIVITY_KEY, String(Date.now()));
    }

    const events: (keyof WindowEventMap)[] = [
      "mousemove",
      "mousedown",
      "keydown",
      "scroll",
      "touchstart",
      "click",
    ];
    events.forEach((ev) => window.addEventListener(ev, updateActivity, { passive: true }));

    const interval = window.setInterval(() => {
      const last = Number(localStorage.getItem(LAST_ACTIVITY_KEY) || Date.now());
      const idleMs = Date.now() - last;

      if (idleMs >= IDLE_TIMEOUT_MS) {
        window.clearInterval(interval);
        performLogout("idle");
      } else if (idleMs >= IDLE_TIMEOUT_MS - IDLE_WARNING_MS) {
        const remaining = Math.max(1, Math.ceil((IDLE_TIMEOUT_MS - idleMs) / 1000));
        setSecondsLeft(remaining);
        setShowIdleWarning(true);
      } else {
        setShowIdleWarning(false);
      }
    }, 1000);

    return () => {
      events.forEach((ev) => window.removeEventListener(ev, updateActivity));
      window.clearInterval(interval);
    };
  }, [ready, user]);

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
      <aside className="sticky top-0 h-screen w-68 shrink-0 overflow-y-auto border-r border-slate-200 bg-slate-900 text-slate-100 flex flex-col justify-between">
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
                        className={`flex items-center justify-between rounded-xl px-3 py-2.5 text-sm font-medium transition ${active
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
                Ví điện tử
              </div>
              <div className="space-y-1">
                <Link
                  href="/dashboard"
                  className={`block rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/dashboard"
                      ? "bg-blue-600 text-white shadow-sm"
                      : "text-slate-300 hover:bg-slate-800 hover:text-white"
                    }`}
                >
                  Tổng quan & Tài khoản
                </Link>

                <Link
                  href="/topup"
                  className={`block rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/topup"
                      ? "bg-blue-600 text-white shadow-sm"
                      : "text-slate-300 hover:bg-slate-800 hover:text-white"
                    }`}
                >
                  💳 Nạp tiền vào tài khoản
                </Link>

                <Link
                  href="/mobile-topup"
                  className={`block rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/mobile-topup"
                      ? "bg-blue-600 text-white shadow-sm"
                      : "text-slate-300 hover:bg-slate-800 hover:text-white"
                    }`}
                >
                  📱 Nạp thẻ điện thoại
                </Link>

                <Link
                  href="/card-exchange"
                  className={`block rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/card-exchange"
                      ? "bg-blue-600 text-white shadow-sm"
                      : "text-slate-300 hover:bg-slate-800 hover:text-white"
                    }`}
                >
                  🔄 Đổi thẻ cào
                </Link>

                <Link
                  href="/buy-card"
                  className={`block rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/buy-card"
                      ? "bg-blue-600 text-white shadow-sm"
                      : "text-slate-300 hover:bg-slate-800 hover:text-white"
                    }`}
                >
                  🎫 Mua mã thẻ
                </Link>

                {/* Collapsible Group: Chuyển tiền */}
                <div>
                  <button
                    type="button"
                    onClick={() => setOpenTransferMenu((v) => !v)}
                    className={`flex w-full items-center justify-between rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/transfer" || pathname === "/beneficiaries"
                        ? "text-white bg-slate-800/80"
                        : "text-slate-300 hover:bg-slate-800 hover:text-white"
                      }`}
                  >
                    <span className="flex items-center gap-2">
                      <span>⇄</span>
                      <span>Chuyển tiền</span>
                    </span>
                    <span className={`text-xs transition-transform ${openTransferMenu ? "rotate-180" : ""}`}>
                      ▾
                    </span>
                  </button>
                  {openTransferMenu && (
                    <div className="mt-1 ml-6 space-y-1 border-l border-slate-700 pl-3">
                      <Link
                        href="/transfer"
                        className={`block rounded-lg px-2.5 py-2 text-sm transition ${pathname === "/transfer"
                            ? "bg-blue-600 text-white font-semibold"
                            : "text-slate-400 hover:bg-slate-800 hover:text-white"
                          }`}
                      >
                        Chuyển tiền
                      </Link>
                      <Link
                        href="/beneficiaries"
                        className={`block rounded-lg px-2.5 py-2 text-sm transition ${pathname === "/beneficiaries"
                            ? "bg-blue-600 text-white font-semibold"
                            : "text-slate-400 hover:bg-slate-800 hover:text-white"
                          }`}
                      >
                        Danh sách thụ hưởng
                      </Link>
                    </div>
                  )}
                </div>

                {/* Collapsible Group: Tiết kiệm và đầu tư */}
                <div>
                  <button
                    type="button"
                    onClick={() => setOpenSavingsMenu((v) => !v)}
                    className={`flex w-full items-center justify-between rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/savings"
                        ? "text-white bg-slate-800/80"
                        : "text-slate-300 hover:bg-slate-800 hover:text-white"
                      }`}
                  >
                    <span className="flex items-center gap-2">
                      <span>🐷</span>
                      <span>Tiết kiệm và đầu tư</span>
                    </span>
                    <span className={`text-xs transition-transform ${openSavingsMenu ? "rotate-180" : ""}`}>
                      ▾
                    </span>
                  </button>
                  {openSavingsMenu && (
                    <div className="mt-1 ml-6 space-y-1 border-l border-slate-700 pl-3">
                      <Link
                        href="/savings?tab=open"
                        className="block rounded-lg px-2.5 py-2 text-sm text-slate-400 hover:bg-slate-800 hover:text-white transition"
                      >
                        Mở tài khoản tiền gửi số
                      </Link>
                      <Link
                        href="/savings?tab=list"
                        className="block rounded-lg px-2.5 py-2 text-sm text-slate-400 hover:bg-slate-800 hover:text-white transition"
                      >
                        Tiền gửi số
                      </Link>
                    </div>
                  )}
                </div>

                <Link
                  href="/statements"
                  className={`block rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/statements"
                      ? "bg-blue-600 text-white shadow-sm"
                      : "text-slate-300 hover:bg-slate-800 hover:text-white"
                    }`}
                >
                  Lịch sử & Xuất Sao kê
                </Link>
                <Link
                  href="/profile"
                  className={`block rounded-xl px-3 py-2.5 text-sm font-medium transition ${pathname === "/profile"
                      ? "bg-blue-600 text-white shadow-sm"
                      : "text-slate-300 hover:bg-slate-800 hover:text-white"
                    }`}
                >
                  Hồ sơ & Bảo mật
                </Link>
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
                className={`rounded px-1.5 py-0.5 text-[10px] font-bold ${user.role === "ADMIN"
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

      {/* Idle Timeout Warning Modal */}
      {showIdleWarning && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-xs">
          <div className="w-full max-w-md rounded-2xl border border-amber-200 bg-white p-6 shadow-2xl">
            <h3 className="text-lg font-bold text-slate-900">Phiên làm việc sắp hết hạn</h3>
            <p className="mt-2 text-sm text-slate-600">
              Bạn đã không thao tác trong một khoảng thời gian. Hệ thống sẽ tự động đăng xuất sau{" "}
              <span className="font-bold text-red-600">{secondsLeft} giây</span> để bảo vệ tài khoản.
            </p>
            <div className="mt-5 flex justify-end gap-3">
              <button
                type="button"
                onClick={() => performLogout("idle")}
                className="rounded-xl border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
              >
                Đăng xuất ngay
              </button>
              <button
                type="button"
                onClick={() => {
                  localStorage.setItem(LAST_ACTIVITY_KEY, String(Date.now()));
                  setShowIdleWarning(false);
                }}
                className="rounded-xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white hover:bg-blue-700"
              >
                Tiếp tục làm việc
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
