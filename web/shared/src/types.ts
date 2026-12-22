// Mirrors the Java records in dev.harbour.bank.*.web. When the backend publishes an OpenAPI
// spec (Week 8 plan), replace these hand-written types with generated ones.

export type AccountType = 'CHEQUING' | 'SAVINGS' | 'TFSA';
export type AccountStatus = 'ACTIVE' | 'FROZEN' | 'CLOSED';
export type Direction = 'DEBIT' | 'CREDIT';

export interface Account {
  id: string;
  customerId: string;
  accountNumber: string;
  type: AccountType;
  currency: string;
  status: AccountStatus;
  createdAt: string;
}

export interface Balance {
  accountId: string;
  currency: string;
  balance: number;
}

export interface Transaction {
  entryId: string;
  postedAt: string;
  description: string | null;
  direction: Direction;
  amount: number;
  currency: string;
  balanceAfter: number;
}

export interface CustomerProfile {
  id: string;
  fullName: string;
  email: string;
  status: string;
  createdAt: string;
}

export interface PageResult<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface MoneyMovementRequest {
  amount: number;
  description?: string;
}

export interface MovementResponse {
  entryId: string;
  postedAt: string;
  amount: number;
  currency: string;
  balanceAfter: number;
}

/** RFC 7807 body produced by ApiExceptionHandler. */
export interface ProblemDetail {
  title?: string;
  status?: number;
  detail?: string;
  errors?: { field: string; message: string }[];
}
