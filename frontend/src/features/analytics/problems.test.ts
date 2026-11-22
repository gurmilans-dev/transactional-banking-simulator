import { describe, expect, it } from 'vitest';
import { ApiError, NetworkError } from '../../shared/api/client';
import type { CashflowReport, SpendingReport } from '../../shared/api/types';
import { analyticsProblem, describeForLog } from './problems';
import { emptyMonthKind, paymentCount } from './queries';

const euros = (amount: string) => ({ amount, currency: 'EUR' });

function spending(categories: SpendingReport['categories'], month = '2026-11'): SpendingReport {
  const total = categories.reduce((sum, row) => sum + Number(row.amount.amount), 0).toFixed(2);
  return { month, currency: 'EUR', total: euros(total), categories };
}

function cashflow(rows: Array<[string, string, string]>): CashflowReport {
  return {
    currency: 'EUR',
    months: rows.map(([month, inflow, outflow]) => ({
      month,
      inflow: euros(inflow),
      outflow: euros(outflow),
      net: euros((Number(inflow) - Number(outflow)).toFixed(2)),
    })),
  };
}

describe('analyticsProblem', () => {
  // The bug of 17 November: a server started before the analytics answered 404 RESOURCE_NOT_FOUND,
  // and the page showed "Risorsa non trovata" with no way forward.
  it('explains a route the server does not have, and offers to retry', () => {
    const problem = analyticsProblem(new ApiError(404, 'RESOURCE_NOT_FOUND', 'req-1', undefined));
    expect(problem.title).toBe('Analisi non disponibili su questo server');
    expect(problem.detail).not.toContain('Risorsa non trovata');
    expect(problem.retry).toBe(true);
  });

  it('keeps apart an ended session, a refused access, a server error and no connection', () => {
    expect(analyticsProblem(new ApiError(401, 'UNAUTHENTICATED', undefined, undefined))).toMatchObject({ title: 'Sessione scaduta', retry: false });
    expect(analyticsProblem(new ApiError(403, 'ACCESS_DENIED', undefined, undefined))).toMatchObject({ title: 'Accesso non consentito', retry: false });
    expect(analyticsProblem(new ApiError(500, 'INTERNAL_ERROR', undefined, undefined))).toMatchObject({ title: 'Errore del server', retry: true });
    expect(analyticsProblem(new ApiError(503, 'SERVICE_UNAVAILABLE', undefined, 1))).toMatchObject({ title: 'Servizio occupato', retry: true });
    expect(analyticsProblem(new NetworkError())).toMatchObject({ title: 'Connessione non riuscita', retry: true });
  });

  it('logs status, code and request identifier, nothing else', () => {
    expect(describeForLog(new ApiError(404, 'RESOURCE_NOT_FOUND', 'req-1', undefined))).toEqual({
      status: 404,
      code: 'RESOURCE_NOT_FOUND',
      requestId: 'req-1',
    });
  });
});

describe('the figures of a month', () => {
  it('counts the payments the report counted', () => {
    const report = spending([
      { category: 'HOUSING', amount: euros('650.00'), share: '0.6', movementCount: 1 },
      { category: 'GROCERIES', amount: euros('45.20'), share: '0.4', movementCount: 3 },
    ]);
    expect(paymentCount(report)).toBe(4);
  });

  it('tells a month with no movements from a month with only income', () => {
    const flows = cashflow([
      ['2026-10', '0.00', '0.00'],
      ['2026-11', '2500.00', '0.00'],
    ]);
    expect(emptyMonthKind(spending([], '2026-10'), flows)).toBe('NO_MOVEMENTS');
    expect(emptyMonthKind(spending([], '2026-11'), flows)).toBe('ONLY_INCOME');
  });

  it('says only "no spending" for a month outside the cash flow, and nothing for a month with spending', () => {
    expect(emptyMonthKind(spending([], '2025-01'), cashflow([['2026-11', '0.00', '0.00']]))).toBe('NO_SPENDING');
    expect(emptyMonthKind(spending([], '2026-11'), undefined)).toBe('NO_SPENDING');
    const withSpending = spending([{ category: 'DINING', amount: euros('12.00'), share: '1', movementCount: 1 }]);
    expect(emptyMonthKind(withSpending, undefined)).toBeNull();
  });
});
