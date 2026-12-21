export type Role = "CUSTOMER" | "ADMIN";

export interface UserDto {
  id: string;
  customerId?: string;
  customerCode?: string;
  nationalId?: string;
  phone?: string;
  username: string;
  fullName: string;
  email?: string;
  role: Role;
  status: "ACTIVE" | "LOCKED" | "INACTIVE";
  totpEnabled: boolean;
  totpResetRequested?: boolean;
  failedLoginAttempts: number;
  lockedUntil?: string;
  createdAt: string;
}

export interface OneTimeTotpSetupDto {
  secret: string;
  otpAuthUri: string;
}

export interface AuthTokenResponse {
  requiresOtp?: boolean;
  accessToken: string;
  refreshToken: string;
  expiresInSeconds: number;
  user: UserDto;
  oneTimeTotpSetup?: OneTimeTotpSetupDto;
}

export interface TotpStatusResponse {
  totpEnabled: boolean;
  totpConfirmed: boolean;
  canViewOneTimeSetup: boolean;
  totpResetRequested: boolean;
  remainingBackupCodes: number;
}

export interface Enable2faResponse {
  user: UserDto;
  oneTimeBackupCodes: string[];
}

export interface ApiResponse<T> {
  success: boolean;
  message: string;
  errorCode?: string;
  data: T;
  timestamp: string;
}

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface Account {
  id: number;
  accountNumber: string;
  userId?: string;
  customerId?: string;
  customerCode?: string;
  nationalId?: string;
  phone?: string;
  email?: string;
  accountName: string;
  accountType: "PAYMENT" | "SAVINGS" | "SYSTEM";
  normalBalance: "DEBIT" | "CREDIT";
  status: "ACTIVE" | "FROZEN" | "CLOSED";
  balance: number | string;
  currency: string;
  interestRate?: number | string;
  termMonths?: number;
  createdAt: string;
}

export interface AccountOpeningRequestItem {
  id: number;
  userId: string;
  customerId: string;
  customerCode?: string;
  fullName: string;
  nationalId?: string;
  phone?: string;
  email?: string;
  requestedAccountType: "PAYMENT" | "SAVINGS";
  status: "PENDING" | "APPROVED" | "REJECTED";
  requestedAt: string;
  reviewedByUserId?: string;
  reviewedByUsername?: string;
  reviewedAt?: string;
  rejectionReason?: string;
  createdAccountId?: number;
  createdAccountNumber?: string;
}

export interface Transaction {
  id: string;
  referenceCode: string;
  type:
    | "INITIAL_DEPOSIT"
    | "INTERNAL_TRANSFER"
    | "SAVING_DEPOSIT"
    | "SAVING_SETTLEMENT"
    | "ADJUSTMENT"
    | "REVERSAL";
  status: "PENDING" | "SUCCESS" | "FAILED" | "REVERSED";
  sourceAccountId?: number;
  sourceAccountNumber?: string;
  destinationAccountId?: number;
  destinationAccountNumber?: string;
  amount: number | string;
  currency: string;
  description?: string;
  idempotencyKey?: string;
  originalTransactionId?: string;
  reversedByTransactionId?: string;
  createdBy?: string;
  createdAt: string;
}

export interface AdjustmentRequestItem {
  id: number;
  referenceTransactionId?: string;
  referenceTransactionCode?: string;
  debitAccountId: number;
  debitAccountNumber: string;
  creditAccountId: number;
  creditAccountNumber: string;
  amount: number | string;
  reason: string;
  status: "PENDING" | "APPROVED" | "REJECTED";
  createdByUserId: string;
  createdByUsername: string;
  createdAt: string;
  reviewedByUserId?: string;
  reviewedByUsername?: string;
  reviewedAt?: string;
  reviewNote?: string;
  adjustmentTransactionId?: string;
  adjustmentTransactionCode?: string;
}

export interface LedgerEntry {
  id: number;
  transactionId: string;
  referenceCode: string;
  accountId: number;
  accountNumber: string;
  entryType: "DEBIT" | "CREDIT";
  amount: number | string;
  // Omitted (undefined) for counterparty accounts to protect recipient balance privacy (Issue 5)
  balanceAfter?: number | string | null;
  description?: string;
  createdAt: string;
}

export interface TransactionDetailResponse {
  transaction: Transaction;
  entries: LedgerEntry[];
}

export interface SavingProduct {
  id: number;
  name: string;
  termMonths: number;
  annualInterestRate: number | string;
  earlySettlementRate: number | string;
  minAmount: number | string;
  maxAmount?: number | string;
  multipleAmount?: number | string;
  active: boolean;
}

export interface SavingDeposit {
  id: string;
  depositNumber: string;
  userId: string;
  sourcePaymentAccountId: number;
  sourcePaymentAccountNumber: string;
  savingAccountId: number;
  savingAccountNumber: string;
  productId: number;
  productName: string;
  termMonths: number;
  annualInterestRate: number | string;
  earlySettlementRate: number | string;
  principalAmount: number | string;
  expectedInterest: number | string;
  settledInterest?: number | string;
  totalSettledAmount?: number | string;
  startDate: string;
  maturityDate: string;
  status: "ACTIVE" | "SETTLED";
  openTransactionRef?: string;
  settleTransactionRef?: string;
  settledAt?: string;
  createdAt: string;
}

export interface CustomerProfile {
  id: string;
  userId: string;
  customerCode: string;
  nationalId: string;
  fullName: string;
  dateOfBirth?: string;
  phone?: string;
  email?: string;
  address?: string;
  kycStatus: string;
  faceMatchScore?: number;
  hasEncryptedMedia?: boolean;
  createdAt?: string;
}

export interface KycMediaMetadata {
  id: string;
  mediaType: "CCCD_FRONT" | "LIVE_SELFIE" | "LIVENESS_VIDEO";
  contentType: string;
  encryptionAlgorithm: string;
  sha256Checksum: string;
  originalSizeBytes: number;
  createdAt: string;
}

export interface AuditLogItem {
  id: string;
  actor: string;
  role: string;
  timestamp: string;
  ipAddress?: string;
  action: string;
  targetEntity: string;
  targetId?: string;
  oldValue?: string;
  newValue?: string;
  status?: string;
  description?: string;
}

export interface AccountReconciliationItem {
  accountId: number;
  accountNumber: string;
  accountName: string;
  accountType: string;
  status?: string;
  normalBalance: string;
  storedBalance: number | string;
  totalDebit: number | string;
  totalCredit: number | string;
  computedLedgerBalance: number | string;
  discrepancy: number | string;
  matched: boolean;
}

export interface AccountGroupReconciliation {
  accountType: "SYSTEM" | "PAYMENT" | "SAVINGS";
  groupLabel: string;
  normalBalance: "DEBIT" | "CREDIT";
  accountCount: number;
  mismatchedCount: number;
  groupTotalDebit: number | string;
  groupTotalCredit: number | string;
  groupStoredBalance: number | string;
  groupComputedBalance: number | string;
  matched: boolean;
  accounts: AccountReconciliationItem[];
}

export interface ReconciliationReport {
  checkedAt: string;
  systemTotalDebit: number | string;
  systemTotalCredit: number | string;
  totalSystemAssetExpenseBalance: number | string;
  totalCustomerLiabilityBalance: number | string;
  systemBalanced: boolean;
  totalAccountsChecked: number;
  mismatchedAccountsCount: number;
  healthy: boolean;
  groups: AccountGroupReconciliation[];
  accounts: AccountReconciliationItem[];
}

const STORAGE_ACCESS = "mb_access_token";
const STORAGE_REFRESH = "mb_refresh_token";
const STORAGE_USER = "mb_user";

export function saveSession(auth: AuthTokenResponse) {
  if (typeof window === "undefined") return;
  localStorage.setItem(STORAGE_ACCESS, auth.accessToken);
  localStorage.setItem(STORAGE_REFRESH, auth.refreshToken);
  localStorage.setItem(STORAGE_USER, JSON.stringify(auth.user));
}

export function updateStoredUser(user: UserDto) {
  if (typeof window === "undefined") return;
  localStorage.setItem(STORAGE_USER, JSON.stringify(user));
}

export function clearSession() {
  if (typeof window === "undefined") return;
  localStorage.removeItem(STORAGE_ACCESS);
  localStorage.removeItem(STORAGE_REFRESH);
  localStorage.removeItem(STORAGE_USER);
}

export function getStoredUser(): UserDto | null {
  if (typeof window === "undefined") return null;
  const raw = localStorage.getItem(STORAGE_USER);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as UserDto;
  } catch {
    return null;
  }
}

export function getAccessToken(): string | null {
  if (typeof window === "undefined") return null;
  return localStorage.getItem(STORAGE_ACCESS);
}

export function newIdempotencyKey(): string {
  if (typeof crypto !== "undefined" && crypto.randomUUID) {
    return crypto.randomUUID();
  }
  return `idemp-${Date.now()}-${Math.random().toString(36).slice(2, 11)}`;
}

let refreshPromise: Promise<boolean> | null = null;

async function tryRotateRefreshToken(): Promise<boolean> {
  const refreshToken = typeof window !== "undefined" ? localStorage.getItem(STORAGE_REFRESH) : null;
  if (!refreshToken) return false;

  if (!refreshPromise) {
    refreshPromise = (async () => {
      try {
        const res = await fetch("/api/v1/auth/refresh", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ refreshToken }),
        });
        if (!res.ok) {
          clearSession();
          return false;
        }
        const json = (await res.json()) as ApiResponse<AuthTokenResponse>;
        if (json.success && json.data) {
          saveSession(json.data);
          return true;
        }
        clearSession();
        return false;
      } catch {
        return false;
      } finally {
        refreshPromise = null;
      }
    })();
  }
  return refreshPromise;
}

export async function apiFetch<T>(
  path: string,
  options: RequestInit = {},
  allowRetry = true
): Promise<T> {
  const headers = new Headers(options.headers || {});
  if (!headers.has("Content-Type") && options.body && !(options.body instanceof FormData)) {
    headers.set("Content-Type", "application/json");
  }
  const token = getAccessToken();
  if (token) {
    headers.set("Authorization", `Bearer ${token}`);
  }

  const res = await fetch(path, { ...options, headers });

  if (
    res.status === 401 &&
    allowRetry &&
    !path.includes("/auth/login") &&
    !path.includes("/auth/register") &&
    !path.includes("/auth/refresh")
  ) {
    const rotated = await tryRotateRefreshToken();
    if (rotated) {
      return apiFetch<T>(path, options, false);
    }
    if (typeof window !== "undefined") {
      clearSession();
      window.location.href = "/login";
    }
    throw new Error("Phiên đăng nhập đã hết hạn, vui lòng đăng nhập lại.");
  }

  const json = (await res.json().catch(() => null)) as ApiResponse<T> | null;
  if (!res.ok || !json || !json.success) {
    throw new Error(json?.message || `Lỗi HTTP ${res.status}`);
  }
  return json.data;
}

export async function fetchProtectedObjectUrl(path: string): Promise<string> {
  const token = getAccessToken();
  const res = await fetch(path, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
    cache: "no-store",
  });
  if (!res.ok) {
    throw new Error(`Không thể giải mã hoặc không đủ quyền xem tệp (${res.status})`);
  }
  const blob = await res.blob();
  return URL.createObjectURL(blob);
}

export async function downloadAuthenticatedFile(path: string, fallbackFilename: string) {
  const token = getAccessToken();
  const res = await fetch(path, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
  });
  if (!res.ok) {
    const errText = await res.text().catch(() => "");
    throw new Error(errText || `Không thể tải file (${res.status})`);
  }
  const blob = await res.blob();
  const cd = res.headers.get("Content-Disposition") || "";
  const match = cd.match(/filename="?([^"]+)"?/);
  const filename = match ? match[1] : fallbackFilename;

  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);
}

export function formatVnd(val: number | string | undefined | null): string {
  if (val === undefined || val === null) return "0 ₫";
  const num = typeof val === "string" ? parseFloat(val) : val;
  if (Number.isNaN(num)) return "0 ₫";
  return (
    new Intl.NumberFormat("vi-VN", {
      maximumFractionDigits: 2,
    }).format(num) + " ₫"
  );
}

export function formatDateTime(iso?: string | null): string {
  if (!iso) return "—";
  return new Date(iso).toLocaleString("vi-VN", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });
}
