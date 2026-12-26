import { describe, expect, it } from 'vitest';
import { HEARD_SCHEMA, Heard, toAction } from '../src/intent.ts';

const flat = ['Rahul', 'Aman', 'Kiran'];
const heard = (over: Partial<Heard>): Heard => ({
  type: 'unclear', amount_rupees: 0, title: '', category: 'other', paid_by: '', split: 'not_said',
  people: [], people_count: 0, from: '', to: '', person: '', period: 'this_month', ...over,
});

describe('toAction', () => {
  it('reads a bill split by the whole flat', () => {
    expect(toAction(heard({ type: 'add_bill', amount_rupees: 1200, title: 'Groceries', category: 'groceries', paid_by: 'me', split: 'everyone', people_count: 4 }), flat))
      .toEqual({ type: 'add_bill', amountPaise: 120000, title: 'Groceries', category: 'groceries', paidBy: 'me', split: 'everyone', people: [], problems: [] });
  });
  it('files a bill by its title when the model only says "other"', () => {
    const filed = (title: string) => toAction(heard({ type: 'add_bill', amount_rupees: 1, title, category: 'other', paid_by: 'me', split: 'only_me' }), flat);
    expect(filed('Groceries')).toMatchObject({ category: 'groceries' });
    expect(filed('Wi-Fi')).toMatchObject({ category: 'wifi' });
    expect(filed('Gas cylinder')).toMatchObject({ category: 'other' });
  });
  it('asks when the number of people does not match the flat', () => {
    const action = toAction(heard({ type: 'add_bill', amount_rupees: 1200, paid_by: 'me', split: 'everyone', people_count: 5 }), flat);
    expect(action.problems).toEqual([{ field: 'split', detail: 'heard 5 people, found 4' }]);
  });
  it('matches names whatever their case and drops repeats', () => {
    const action = toAction(heard({ type: 'add_bill', amount_rupees: 300, paid_by: 'RAHUL', split: 'some', people: ['me', 'rahul', 'Rahul'] }), flat);
    expect(action).toMatchObject({ paidBy: 'Rahul', people: ['me', 'Rahul'], problems: [] });
  });
  it('never swaps an unknown name for a roommate', () => {
    const action = toAction(heard({ type: 'add_repayment', amount_rupees: 300, from: 'Rohit', to: 'me' }), flat);
    expect(action).toMatchObject({ from: null, to: 'me', problems: [{ field: 'payer', detail: 'Rohit' }] });
  });
  it('asks for a missing, negative or absurd amount', () => {
    for (const amount_rupees of [0, -5, 1e12, Number.NaN]) {
      const action = toAction(heard({ type: 'add_repayment', amount_rupees, from: 'Rahul', to: 'me' }), flat);
      expect(action).toMatchObject({ amountPaise: null });
      expect(action.problems[0]?.field).toBe('amount');
    }
  });
  it('keeps paise exact', () => {
    expect(toAction(heard({ type: 'add_repayment', amount_rupees: 33.33, from: 'Rahul', to: 'me' }), flat)).toMatchObject({ amountPaise: 3333 });
  });
  it('rejects a repayment from someone to themselves', () => {
    expect(toAction(heard({ type: 'add_repayment', amount_rupees: 10, from: 'me', to: 'me' }), flat).problems).toHaveLength(1);
  });
  it('sends the model a schema that covers every field', () => {
    expect(Object.keys(HEARD_SCHEMA.properties).sort()).toEqual(Object.keys(Heard.shape).sort());
  });
});
