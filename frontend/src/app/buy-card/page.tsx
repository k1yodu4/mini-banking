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

interface CardValueItem {
  service_code?: string;
  value: number;
  discount?: number;
}

interface CardProduct {
  name: string;
  slug?: string;
  service_code: string;
  image?: string;
  imgurl?: string;
  cardvalue?: CardValueItem[];
}

interface CardItem {
  name?: string;
  serial: string;
  code: string;
  expired?: string;
}

interface CardPurchaseOrder {
  id: string;
  requestId: string;
  sourceAccountNumber: string;
  serviceCode: string;
  cardValue: number;
  qty: number;
  totalAmount: number;
  status: string;
  nappayOrderCode?: string;
  cardsJson?: string;
  refunded: boolean;
  message?: string;
  createdAt: string;
}

const GAME_CODES = new Set(["GARENA", "ZING", "VCOIN", "APPOTA", "CAROT", "TEAM", "FUNCARD"]);

const FALLBACK_PRODUCTS: CardProduct[] = [
  { name: "Thẻ Viettel", service_code: "VIETTEL", cardvalue: [10000, 20000, 50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 2 })) },
  { name: "Thẻ Vinaphone", service_code: "VINAPHONE", cardvalue: [10000, 20000, 50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 3 })) },
  { name: "Thẻ Mobifone", service_code: "MOBIFONE", cardvalue: [10000, 20000, 50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 3 })) },
  { name: "Thẻ Vietnamobile", service_code: "VNMOBI", cardvalue: [20000, 50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 3 })) },
  { name: "Thẻ Scoin", service_code: "SCOIN", cardvalue: [50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 2 })) },
  { name: "Thẻ Gosu", service_code: "GOSU", cardvalue: [50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 2 })) },
  { name: "Thẻ Sohacoin", service_code: "SOHACOIN", cardvalue: [50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 2 })) },
  { name: "Thẻ Vega", service_code: "VEGA", cardvalue: [50000, 100000, 200000].map((v) => ({ value: v, discount: 2 })) },
  { name: "Thẻ Kaspersky", service_code: "KASPERSKY", cardvalue: [100000, 200000, 500000].map((v) => ({ value: v, discount: 2 })) },
  { name: "Thẻ Garena", service_code: "GARENA", cardvalue: [20000, 50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 3 })) },
  { name: "Thẻ Zing", service_code: "ZING", cardvalue: [20000, 50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 3 })) },
  { name: "Thẻ Vcoin", service_code: "VCOIN", cardvalue: [20000, 50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 3 })) },
  { name: "Thẻ Appota", service_code: "APPOTA", cardvalue: [50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 2 })) },
  { name: "Thẻ Cà Rốt (TeaM)", service_code: "TEAM", cardvalue: [20000, 50000, 100000, 200000].map((v) => ({ value: v, discount: 2 })) },
  { name: "Thẻ Funcard", service_code: "FUNCARD", cardvalue: [50000, 100000, 200000, 500000].map((v) => ({ value: v, discount: 2 })) },
];

const BRAND_COLORS: Record<string, string> = {
  VIETTEL: "from-emerald-500 to-teal-600",
  VINAPHONE: "from-sky-500 to-blue-600",
  MOBIFONE: "from-blue-600 to-indigo-700",
  VNMOBI: "from-orange-400 to-amber-500",
  SCOIN: "from-amber-400 to-orange-500",
  GOSU: "from-orange-500 to-red-500",
  SOHACOIN: "from-lime-500 to-emerald-500",
  VEGA: "from-slate-800 to-slate-900",
  KASPERSKY: "from-teal-700 to-emerald-800",
  GARENA: "from-red-600 to-rose-700",
  ZING: "from-cyan-500 to-blue-500",
  VCOIN: "from-amber-500 to-slate-700",
  APPOTA: "from-sky-500 to-cyan-600",
  TEAM: "from-green-600 to-lime-600",
  FUNCARD: "from-orange-500 to-amber-600",
};

function fmtVnd(n?: number | null) {
  if (n == null) return "0";
  return new Intl.NumberFormat("vi-VN").format(Math.round(Number(n)));
}

function parseCards(json?: string): CardItem[] {
  if (!json) return [];
  try {
    const arr = JSON.parse(json);
    return Array.isArray(arr) ? arr : [];
  } catch {
    return [];
  }
}

export default function BuyCardPage() {
  const [accounts, setAccounts] = useState<AccountDto[]>([]);
  const [products, setProducts] = useState<CardProduct[]>(FALLBACK_PRODUCTS);
  const [orders, setOrders] = useState<CardPurchaseOrder[]>([]);

  const [accountNumber, setAccountNumber] = useState("");
  const [selectedProduct, setSelectedProduct] = useState<CardProduct>(FALLBACK_PRODUCTS[0]);
  const [value, setValue] = useState(50000);
  const [qty, setQty] = useState(1);

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const loadAll = useCallback(async () => {
    try {
      const [accRes, prodRes, ordRes] = await Promise.all([
        apiFetch<AccountDto[]>("/api/v1/accounts"),
        apiFetch<CardProduct[]>("/api/v1/card-purchase/products").catch(() => []),
        apiFetch<CardPurchaseOrder[]>("/api/v1/card-purchase/my"),
      ]);
      const active = (accRes || []).filter((a) => a.accountType === "PAYMENT" && a.status === "ACTIVE");
      setAccounts(active);
      if (active.length > 0) setAccountNumber((prev) => prev || active[0].accountNumber);

      if (Array.isArray(prodRes) && prodRes.length > 0) {
        setProducts(prodRes);
        setSelectedProduct((prev) => {
          const found = prodRes.find((p) => p.service_code === prev.service_code);
          return found || prodRes[0];
        });
      }
      setOrders(ordRes || []);
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : "Không thể tải dữ liệu mua thẻ");
    }
  }, []);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  function selectProduct(p: CardProduct) {
    setSelectedProduct(p);
    if (p.cardvalue && p.cardvalue.length > 0) {
      setValue(p.cardvalue[0].value);
    }
  }

  async function handleBuy(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    setNotice("");
    setLoading(true);
    try {
      const idemKey = `BUY-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
      const res = await apiFetch<CardPurchaseOrder>("/api/v1/card-purchase", {
        method: "POST",
        headers: { "Idempotency-Key": idemKey },
        body: JSON.stringify({
          accountNumber,
          serviceCode: selectedProduct.service_code,
          value,
          qty,
        }),
      });
      if (res.status === "SUCCESS") {
        setNotice(`Mua thành công ${res.qty} ${selectedProduct.name} ${fmtVnd(res.cardValue)} đ!`);
      } else if (res.status === "PROCESSING") {
        setNotice(`Đơn ${res.requestId} đang chờ mã thẻ. Hãy bấm Tải lại thẻ (không mua lại).`);
      } else {
        setError(`Mua thẻ thất bại (đã hoàn tiền): ${res.message || ""}`);
      }
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Mua thẻ thất bại");
    } finally {
      setLoading(false);
    }
  }

  async function handleRedownload(requestId: string) {
    setError("");
    setNotice("");
    try {
      const res = await apiFetch<CardPurchaseOrder>(`/api/v1/card-purchase/${requestId}/redownload`, { method: "POST" });
      setNotice(`Đã cập nhật đơn ${requestId}: ${res.status}`);
      await loadAll();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Tải lại thẻ thất bại");
    }
  }

  function copy(text: string, label: string) {
    navigator.clipboard.writeText(text);
    setNotice(`Đã sao chép ${label}: ${text}`);
  }

  const telcoProducts = products.filter((p) => !GAME_CODES.has(p.service_code.toUpperCase()));
  const gameProducts = products.filter((p) => GAME_CODES.has(p.service_code.toUpperCase()));
  const denomList: CardValueItem[] =
    selectedProduct.cardvalue && selectedProduct.cardvalue.length > 0
      ? selectedProduct.cardvalue
      : [10000, 20000, 50000, 100000, 200000, 500000].map((v) => ({ value: v }));

  const resolveCardImage = (p: CardProduct): string => {
    const raw = (p.imgurl || p.image || "").trim();
    if (!raw || raw === "...") return "";
    if (raw.startsWith("http://") || raw.startsWith("https://")) return raw;
    if (raw.startsWith("//")) return `https:${raw}`;
    if (raw.startsWith("/")) return `https://nappay.vn${raw}`;
    return `https://nappay.vn/${raw}`;
  };

  const [failedImages, setFailedImages] = useState<Record<string, boolean>>({});

  const renderGrid = (items: CardProduct[]) => (
    <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 md:grid-cols-5 lg:grid-cols-6">
      {items.map((p) => {
        const active = selectedProduct.service_code === p.service_code;
        const img = resolveCardImage(p);
        const showImg = img && !failedImages[p.service_code];
        const grad = BRAND_COLORS[p.service_code.toUpperCase()] || "from-slate-600 to-slate-800";
        return (
          <button
            key={p.service_code}
            type="button"
            onClick={() => selectProduct(p)}
            className={`group flex flex-col items-center rounded-xl border bg-white p-2.5 text-center transition hover:shadow-md ${active ? "border-blue-600 ring-2 ring-blue-200" : "border-slate-200 hover:border-blue-300"
              }`}
          >
            {showImg ? (
              <img
                src={img}
                alt={p.name}
                onError={() => setFailedImages((prev) => ({ ...prev, [p.service_code]: true }))}
                className="h-14 w-full rounded-lg object-contain bg-slate-50 p-1"
              />
            ) : (
              <div className={`flex h-14 w-full items-center justify-center rounded-lg bg-gradient-to-br ${grad} text-xs font-extrabold tracking-wide text-white shadow-inner`}>
                {p.service_code}
              </div>
            )}
            <span className="mt-2 line-clamp-2 text-xs font-semibold text-slate-700 group-hover:text-blue-700">
              {p.name}
            </span>
          </button>
        );
      })}
    </div>
  );

  return (
    <AppShell>
      <div className="mx-auto max-w-6xl space-y-6">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">MUA THẺ CÀO</h1>
          <p className="text-sm text-slate-500">
            Tự động đồng bộ danh sách thẻ điện thoại, dịch vụ &amp; thẻ game từ API Nappay.vn.
          </p>
        </div>

        {error && <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>}
        {notice && <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</div>}

        {/* Card Selector Grid */}
        <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-sm space-y-6">
          <div>
            <h2 className="mb-3 text-center text-base font-bold text-slate-800">Thẻ điện thoại &amp; dịch vụ</h2>
            {renderGrid(telcoProducts)}
          </div>
          {gameProducts.length > 0 && (
            <div>
              <h2 className="mb-3 text-center text-base font-bold text-slate-800">Thẻ game</h2>
              {renderGrid(gameProducts)}
            </div>
          )}
        </div>

        {/* Purchase Form + Order History */}
        <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
          <form onSubmit={handleBuy} className="lg:col-span-5 space-y-4 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
            <h2 className="text-base font-bold text-slate-900">Mua: <span className="text-blue-700">{selectedProduct.name}</span></h2>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Tài khoản thanh toán</label>
              <select value={accountNumber} onChange={(e) => setAccountNumber(e.target.value)} className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm">
                {accounts.map((a) => (
                  <option key={a.id} value={a.accountNumber}>{a.accountNumber} — {a.accountName} ({fmtVnd(a.balance)} đ)</option>
                ))}
              </select>
            </div>

            <div>
              <label className="mb-2 block text-xs font-semibold text-slate-600">Chọn mệnh giá</label>
              <div className="grid grid-cols-3 gap-2">
                {denomList.map((d) => (
                  <button
                    key={d.value}
                    type="button"
                    onClick={() => setValue(d.value)}
                    className={`rounded-xl border py-2 text-center transition ${value === d.value ? "border-blue-600 bg-blue-50 text-blue-900" : "border-slate-200 hover:border-blue-300"
                      }`}
                  >
                    <div className="text-xs font-bold">{fmtVnd(d.value)} đ</div>
                    {d.discount != null && d.discount > 0 && (
                      <div className="text-[10px] font-semibold text-emerald-600">CK {d.discount}%</div>
                    )}
                  </button>
                ))}
              </div>
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-slate-600">Số lượng (1 – 20)</label>
              <input type="number" min={1} max={20} value={qty} onChange={(e) => setQty(Math.max(1, Math.min(20, Number(e.target.value) || 1)))}
                className="w-full rounded-xl border border-slate-300 px-3 py-2.5 text-sm font-semibold" />
            </div>

            <div className="rounded-xl border border-slate-200 bg-slate-50 p-3 flex items-center justify-between text-sm">
              <span className="text-slate-600">Tổng thanh toán:</span>
              <span className="text-lg font-bold text-blue-700">{fmtVnd(value * qty)} VND</span>
            </div>

            <button type="submit" disabled={loading || accounts.length === 0} className="w-full rounded-xl bg-blue-600 py-3 text-sm font-bold text-white hover:bg-blue-700 disabled:opacity-50">
              {loading ? "Đang mua thẻ..." : `Thanh toán ${fmtVnd(value * qty)} VND`}
            </button>
          </form>

          <div className="lg:col-span-7 rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-base font-bold text-slate-900">Kho mã thẻ đã mua</h2>
              <button type="button" onClick={loadAll} className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs hover:bg-slate-50">Làm mới</button>
            </div>
            {orders.length === 0 ? (
              <div className="py-8 text-center text-sm text-slate-400">Chưa có đơn mua thẻ nào.</div>
            ) : (
              <div className="space-y-3">
                {orders.map((o) => {
                  const cards = parseCards(o.cardsJson);
                  return (
                    <div key={o.id} className="rounded-xl border border-slate-200 p-4 space-y-2">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div>
                          <span className="font-mono text-xs font-bold text-slate-800">{o.requestId}</span>
                          <span className="ml-2 text-xs font-semibold text-slate-600">{o.qty}x {o.serviceCode} {fmtVnd(o.cardValue)} đ</span>
                        </div>
                        <div className="flex items-center gap-2">
                          <span className={`rounded-full px-2.5 py-0.5 text-xs font-bold ${o.status === "SUCCESS" ? "bg-emerald-100 text-emerald-800"
                              : o.status === "PROCESSING" ? "bg-blue-100 text-blue-800"
                                : "bg-red-100 text-red-800"
                            }`}>{o.status}</span>
                          {o.status === "PROCESSING" && (
                            <button type="button" onClick={() => handleRedownload(o.requestId)} className="rounded-lg bg-blue-600 px-2.5 py-1 text-xs font-semibold text-white hover:bg-blue-700">
                              Tải lại thẻ
                            </button>
                          )}
                        </div>
                      </div>
                      {cards.length > 0 && (
                        <div className="space-y-1.5 pt-2 border-t border-slate-100">
                          {cards.map((c, idx) => (
                            <div key={idx} className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-slate-50 px-3 py-2 text-xs">
                              <div>
                                <span className="text-slate-500">Seri:</span> <span className="font-mono font-semibold">{c.serial}</span>
                                <span className="mx-2 text-slate-300">|</span>
                                <span className="text-slate-500">Mã nạp:</span> <span className="font-mono font-bold text-blue-700">{c.code}</span>
                                {c.expired && <span className="ml-2 text-slate-400">(HSD: {c.expired})</span>}
                              </div>
                              <button type="button" onClick={() => copy(c.code, "mã nạp")} className="rounded border border-slate-300 bg-white px-2 py-0.5 font-medium hover:bg-slate-100">
                                Copy mã
                              </button>
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </div>
      </div>
    </AppShell>
  );
}
