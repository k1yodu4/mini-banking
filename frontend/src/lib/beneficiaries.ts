import { getStoredUser } from "@/lib/api";

export interface Beneficiary {
  id: string;
  accountNumber: string;
  accountName: string;
  bankName: string;
  nickname: string;
  createdAt: string;
}

function getStorageKey(): string {
  const user = getStoredUser();
  return user ? `mb_beneficiaries_${user.id}` : "mb_beneficiaries_guest";
}

export function loadBeneficiaries(): Beneficiary[] {
  if (typeof window === "undefined") return [];
  try {
    const raw = localStorage.getItem(getStorageKey());
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export function saveBeneficiaries(list: Beneficiary[]) {
  if (typeof window === "undefined") return;
  localStorage.setItem(getStorageKey(), JSON.stringify(list));
}

export function upsertBeneficiary(
  accountNumber: string,
  accountName: string,
  nickname?: string
): Beneficiary[] {
  const cleanNum = accountNumber.trim();
  const cleanName = accountName.trim();
  const finalNick =
    nickname && nickname.trim() ? nickname.trim() : `${cleanNum}/${cleanName}`;

  const list = loadBeneficiaries();
  const existingIdx = list.findIndex((b) => b.accountNumber === cleanNum);

  if (existingIdx >= 0) {
    list[existingIdx] = {
      ...list[existingIdx],
      accountName: cleanName,
      nickname: finalNick,
    };
  } else {
    list.unshift({
      id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
      accountNumber: cleanNum,
      accountName: cleanName,
      bankName: "Mini-Banking (MB)",
      nickname: finalNick,
      createdAt: new Date().toISOString(),
    });
  }

  saveBeneficiaries(list);
  return list;
}

export function updateBeneficiaryNickname(id: string, nickname: string): Beneficiary[] {
  const list = loadBeneficiaries().map((b) =>
    b.id === id ? { ...b, nickname: nickname.trim() || `${b.accountNumber}/${b.accountName}` } : b
  );
  saveBeneficiaries(list);
  return list;
}

export function deleteBeneficiary(id: string): Beneficiary[] {
  const list = loadBeneficiaries().filter((b) => b.id !== id);
  saveBeneficiaries(list);
  return list;
}
