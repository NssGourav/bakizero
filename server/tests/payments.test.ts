import { describe, expect, it } from 'vitest';
import { toPayments } from '../src/payments.ts';

const one = (row: object) => toPayments({ payments: [row] });

describe('toPayments', () => {
  it('accepts statement rows, which have no status or time', () => {
    expect(one({ status: null, direction: 'received', amount: 200, other_person: ' RAHUL  SHARMA ', owner: 'Meera Nair', note: null, date: '2026-12-26', time: null, reference: null }))
      .toEqual({ payments: [{ direction: 'IN', amountPaise: 20000, who: 'RAHUL SHARMA', owner: 'Meera Nair', note: null, date: '2026-12-26', time: null, reference: null }], skipped: 0 });
  });
  it('skips payments that did not go through', () => {
    for (const status of ['Failed', 'pending', 'Processing', 'Unsuccessful', 'reversed']) expect(one({ status, direction: 'paid', amount: 1 })).toEqual({ payments: [], skipped: 1 });
  });
  it('skips rows without a clear amount or direction instead of guessing', () => {
    for (const row of [{ direction: 'received' }, { direction: 'received', amount: 0 }, { direction: 'received', amount: 'abc' }, { amount: 10 }, { direction: 'sideways', amount: 10 }, 'junk'])
      expect(toPayments({ payments: [row] })).toEqual({ payments: [], skipped: 1 });
  });
  it('drops dates, times and references that cannot be real', () => {
    expect(one({ direction: 'paid', amount: 1, date: '2026-02-31', time: '25:00', reference: 'T2612' }).payments[0]).toMatchObject({ date: null, time: null, reference: null });
    expect(one({ direction: 'paid', amount: 1, reference: 'UTR 1234 5678 9012' }).payments[0]).toMatchObject({ reference: '123456789012' });
  });
  it('copes with an empty or odd reply', () => {
    for (const raw of [null, {}, { payments: null }, []]) expect(toPayments(raw)).toEqual({ payments: [], skipped: 0 });
  });
});
