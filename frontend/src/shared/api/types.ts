import type { Money } from '../money/money';

// The bodies of the API specification (§11) the front end uses.

export interface User {
  id: string;
  email: string;
  fullName: string;
  roles: string[];
  createdAt: string;
}

export interface TokenResponse {
  accessToken: string;
  tokenType: 'Bearer';
  expiresIn: number;
  user: User;
}

export interface Account {
  id: string;
  accountNumber: string;
  displayName: string;
  product: 'CHECKING' | 'SAVINGS' | null;
  currency: string;
  balance: Money;
  status: 'ACTIVE' | 'FROZEN' | 'CLOSED';
  openedAt: string;
}

export interface PartyRef {
  accountNumber: string;
  displayName: string;
  ownedByCaller: boolean;
}

export interface Movement {
  sequence: number;
  transferId: string;
  type: 'TRANSFER' | 'DEPOSIT' | 'WITHDRAWAL' | 'REVERSAL';
  direction: 'DEBIT' | 'CREDIT';
  amount: Money;
  balanceAfter: Money;
  counterparty: PartyRef;
  description: string | null;
  category: string | null;
  postedAt: string;
}

export interface Page<T> {
  items: T[];
  nextCursor: string | null;
}

export interface Payee {
  accountNumber: string;
  holderName: string;
  currency: string;
  canReceive: boolean;
}

export interface Transfer {
  id: string;
  type: string;
  source: PartyRef;
  destination: PartyRef;
  amount: Money;
  description: string | null;
  category: string | null;
  postedAt: string;
}

export interface CreateTransferRequest {
  sourceAccountId: string;
  destinationAccountNumber: string;
  amount: Money;
  description?: string;
  category?: string;
}

export interface OperationCheck {
  idempotencyKey: string;
  status: 'COMPLETED' | 'IN_PROGRESS';
  operation?: string;
  completedAt?: string;
  response?: { status: number; location: string | null; body: unknown };
}

export interface SpendingReport {
  month: string;
  currency: string;
  total: Money;
  categories: { category: string; amount: Money; share: string; movementCount: number }[];
}

export interface CashflowReport {
  currency: string;
  months: { month: string; inflow: Money; outflow: Money; net: Money }[];
}