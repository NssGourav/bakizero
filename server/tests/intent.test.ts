import { describe, expect, it } from 'vitest';
import { HEARD_SCHEMA, Heard, heardSchema, plainAnswer, prompt, toAction } from '../src/intent.ts';

const flat = ['Rahul', 'Aman', 'Kiran'];
const heard = (over: Partial<Heard>): Heard => ({
  type: 'unclear', amount_rupees: 0, title: '', category: 'other', paid_by: '', split: 'not_said',
  people: [], people_count: 0, from: '', to: '', person: '', bill: '', period: 'this_month', ...over,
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
  it('only accepts a bill it was asked about', () => {
    const answer = (bill: string) => toAction(heard({ type: 'yes', bill }), flat, ['Groceries', 'Wi-Fi']);
    expect(answer('wi-fi')).toEqual({ type: 'yes', person: null, bill: 'Wi-Fi', problems: [] });
    expect(answer('Rent')).toEqual({ type: 'yes', person: null, bill: null, problems: [] });
  });
  it('takes a name as the answer to who sent it, and flags a stranger', () => {
    const answer = (person: string) => toAction(heard({ type: 'yes', person }), flat, []);
    expect(answer('rahul')).toMatchObject({ person: 'Rahul', problems: [] });
    expect(answer('Vikram')).toMatchObject({ person: null, problems: [{ field: 'payer', detail: 'Vikram' }] });
  });
  it('cannot turn an answer about a payment into a new entry', () => {
    expect(heardSchema(true).properties.type.enum).toEqual(['yes', 'no', 'unclear']);
    expect(heardSchema(false).properties.type.enum).toContain('add_bill');
  });
  it('settles a plain yes or no without the model, in either script', () => {
    for (const said of ['हाँ।', 'हां हां', 'हाँ जी।', 'ठीक है।', 'Haan!', 'theek hai', 'Yes.', 'OK']) expect(plainAnswer(said)?.type, said).toBe('yes');
    for (const said of ['नहीं।', 'नहीं नहीं।', 'ना', 'Nahi', 'No.']) expect(plainAnswer(said)?.type, said).toBe('no');
    for (const said of ['नहीं, वाई-फ़ाई के लिए', 'haan wifi ke liye', 'yes but not all of it', 'Rahul ne', '', '...']) expect(plainAnswer(said), said).toBeNull();
  });
  it('mentions the payment only when the app is asking about one', () => {
    expect(prompt(flat)).not.toContain('Open bills');
    expect(prompt(flat, [])).toContain('Open bills: none');
    expect(prompt(flat, ['Wi-Fi'])).toContain('Open bills: "Wi-Fi"');
  });
  it('sends the model a schema that covers every field', () => {
    expect(Object.keys(HEARD_SCHEMA.properties).sort()).toEqual(Object.keys(Heard.shape).sort());
  });
});
