import { z } from 'zod';

const text = (description: string) => ({ type: 'string', description });

/** One schema for both kinds of document: a receipt is simply a list with one payment in it. */
export const PAYMENTS_SCHEMA = {
  type: 'object',
  properties: {
    payments: {
      type: 'array',
      description: 'Every payment shown. A receipt has one; a statement has one per transaction row. Leave out opening and closing balances.',
      items: {
        type: 'object',
        properties: {
          status: text('successful, failed or pending. Empty if not shown'),
          direction: text('received if money came in to the owner of this receipt or statement, paid if money went out'),
          amount: { type: 'number', description: 'Amount of the payment in INR, never the balance' },
          other_person: text('Name of the other person or shop, without bank or UPI codes'),
          owner: text('Name of the person whose app or account this is, if it is shown. Empty if not shown'),
          note: text('Message written with the payment'),
          date: text('Date as YYYY-MM-DD'),
          time: text('Time as 24-hour HH:MM'),
          reference: text('12-digit UTR, UPI reference number or UPI transaction ID'),
        },
      },
    },
  },
};

const Row = z.object({
  status: z.string().nullish(), direction: z.string().nullish(), amount: z.coerce.number().nullish(),
  other_person: z.string().nullish(), owner: z.string().nullish(), note: z.string().nullish(), date: z.string().nullish(),
  time: z.string().nullish(), reference: z.coerce.string().nullish(),
});

export interface FoundPayment {
  direction: 'IN' | 'OUT';
  amountPaise: number;
  who: string | null;
  /** Whose receipt it is. A roommate's own screenshot says "paid to you". */
  owner: string | null;
  note: string | null;
  date: string | null;
  time: string | null;
  reference: string | null;
}

/** Keeps completed payments with a clear amount and direction. The rest are counted, so the app can say so. */
export function toPayments(raw: unknown): { payments: FoundPayment[]; skipped: number } {
  const rows = z.object({ payments: z.array(z.unknown()).nullish() }).safeParse(raw).data?.payments ?? [];
  const payments: FoundPayment[] = [];
  for (const row of rows) {
    const { data } = Row.safeParse(row);
    const paise = Math.round((data?.amount ?? 0) * 100);
    const direction = readDirection(data?.direction);
    if (!data || !direction || !(paise > 0 && paise <= 1_00_00_000_00) || !completed(data.status)) continue;
    const digits = (data.reference ?? '').replace(/\D/g, '');
    payments.push({
      direction,
      amountPaise: paise,
      who: clean(data.other_person, 60),
      owner: clean(data.owner, 60),
      note: clean(data.note, 80),
      date: realDate(data.date),
      time: /^([01]\d|2[0-3]):[0-5]\d$/.test(data.time ?? '') ? data.time! : null,
      reference: digits.length === 12 ? digits : null,
    });
  }
  return { payments, skipped: rows.length - payments.length };
}

function readDirection(value: string | null | undefined): 'IN' | 'OUT' | null {
  const said = (value ?? '').toLowerCase();
  if (/receiv|credit/.test(said)) return 'IN';
  if (/paid|sent|debit/.test(said)) return 'OUT';
  return null;
}

/** Statements list completed payments without a status, so only a stated problem rules a row out. */
function completed(status: string | null | undefined): boolean {
  return !/fail|declin|pending|process|revers|cancel|unsuccess/i.test(status ?? '');
}

function clean(value: string | null | undefined, max: number): string | null {
  return (value ?? '').replace(/\s+/g, ' ').trim().slice(0, max) || null;
}

function realDate(value: string | null | undefined): string | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value ?? '');
  if (!match) return null;
  const date = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(date.getTime()) && date.toISOString().startsWith(value!) ? value! : null;
}

export type DocumentKind = { name: string; type: string };

/** Goes by the first bytes, not by the name or type the sender claims. */
export function documentKind(bytes: Uint8Array): DocumentKind | null {
  const starts = (...head: number[]) => head.every((byte, i) => bytes[i] === byte);
  if (starts(0x89, 0x50, 0x4e, 0x47)) return { name: 'payment.png', type: 'image/png' };
  if (starts(0xff, 0xd8, 0xff)) return { name: 'payment.jpg', type: 'image/jpeg' };
  if (starts(0x25, 0x50, 0x44, 0x46)) return { name: 'statement.pdf', type: 'application/pdf' };
  return null;
}

export function isLockedPdf(bytes: Uint8Array): boolean {
  return Buffer.from(bytes.buffer, bytes.byteOffset, bytes.byteLength).includes('/Encrypt');
}
