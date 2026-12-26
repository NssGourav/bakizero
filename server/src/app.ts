import { Hono } from 'hono';
import { bodyLimit } from 'hono/body-limit';
import { z } from 'zod';
import { type Action, plainAnswer, toAction } from './intent.ts';
import { documentKind, isLockedPdf, toPayments } from './payments.ts';
import { type Sarvam, UserFacingError } from './sarvam.ts';

/** 30 seconds of 16 kHz mono 16-bit audio, the longest clip Saaras accepts in one request. */
const MAX_AUDIO_BYTES = 30 * 16000 * 2 + 1024;

const MAX_DOCUMENT_BYTES = 10 * 1024 * 1024;

const Name = z.string().trim().min(1).max(40);
const Roommates = z.array(Name).max(15);
const Language = z.enum(['hi-IN', 'en-IN']);
const Say = z.object({ text: z.string().trim().min(1).max(500), language: Language });
/** Open bill titles, sent only while the app is asking about a payment. */
const Bills = z.array(z.string().trim().min(1).max(40)).max(20).nullable();
const Understand = z.object({ text: z.string().trim().min(1).max(500), roommates: Roommates, bills: Bills.default(null) });

const limit = (maxSize: number, message: string) => bodyLimit({ maxSize: maxSize + 8 * 1024, onError: (c) => c.json({ error: message }, 413) });

export function createApp(sarvam: Sarvam): Hono {
  const app = new Hono();
  app.use('/v1/listen', limit(MAX_AUDIO_BYTES, 'That recording is too long. Keep it under 30 seconds.'));
  app.use('/v1/payments', limit(MAX_DOCUMENT_BYTES, 'That file is too big. Share one month at a time.'));
  app.use('/v1/understand', limit(0, 'That is too long.'));
  app.use('/v1/say', limit(0, 'That is too long.'));

  /** `bills` is null unless the app is asking about a payment. */
  const read = async (said: string, roommates: string[], bills: string[] | null): Promise<Action> =>
    (bills && plainAnswer(said)) || toAction(await sarvam.understand(said, roommates, bills), roommates, bills);

  app.get('/health', (c) => c.json({ ok: true, voice: sarvam.configured }));

  app.post('/v1/listen', async (c) => {
    const form = await c.req.parseBody();
    const audio = form['audio'];
    const roommates = Roommates.safeParse(parse(form['roommates']));
    const bills = Bills.safeParse(parse(form['bills']) ?? null);
    const asked = Language.nullable().safeParse(form['language'] ?? null);
    if (!(audio instanceof File) || !roommates.success || !bills.success || !asked.success) return c.json({ error: 'Send a recording and the roommates.' }, 400);
    const wav = new Uint8Array(await audio.arrayBuffer());
    if (!isWav(wav)) return c.json({ error: 'The recording must be a WAV file.' }, 400);
    const { transcript, language } = await sarvam.transcribe(wav, [...roommates.data, ...(bills.data ?? [])], asked.data);
    return c.json({ transcript, language, action: await read(transcript, roommates.data, bills.data) });
  });

  /** The same step for typed sentences, so the app works in a noisy room. */
  app.post('/v1/understand', async (c) => {
    const body = Understand.safeParse(await c.req.json().catch(() => null));
    if (!body.success) return c.json({ error: 'Send a sentence and the roommates.' }, 400);
    const { text, roommates, bills } = body.data;
    return c.json({ transcript: text, language: null, action: await read(text, roommates, bills) });
  });

  app.post('/v1/payments', async (c) => {
    const file = (await c.req.parseBody())['file'];
    if (!(file instanceof File)) return c.json({ error: 'Send a screenshot or a statement.' }, 400);
    const bytes = new Uint8Array(await file.arrayBuffer());
    const kind = documentKind(bytes);
    if (!kind) return c.json({ error: 'Send a PNG or JPEG screenshot, or a PDF statement.' }, 400);
    if (kind.type === 'application/pdf' && isLockedPdf(bytes)) return c.json({ error: 'This PDF has a password. Share an unlocked copy or screenshots instead.' }, 422);
    return c.json(toPayments(await sarvam.readPayments(bytes, kind)));
  });

  app.post('/v1/say', async (c) => {
    const body = Say.safeParse(await c.req.json().catch(() => null));
    if (!body.success) return c.json({ error: 'Send a short sentence in Hindi or English.' }, 400);
    const mp3 = await sarvam.speak(body.data.text, body.data.language);
    return c.body(new Uint8Array(mp3), 200, { 'Content-Type': 'audio/mpeg' });
  });

  app.notFound((c) => c.json({ error: 'Not found' }, 404));
  app.onError((error, c) => {
    if (error instanceof UserFacingError) return c.json({ error: error.message }, error.status);
    console.error('Unexpected error:', error.name);
    return c.json({ error: 'Something went wrong. Please try again.' }, 500);
  });
  return app;
}

function parse(value: unknown): unknown {
  try {
    return typeof value === 'string' ? JSON.parse(value) : null;
  } catch {
    return null;
  }
}

function isWav(bytes: Uint8Array): boolean {
  const tag = (at: number) => String.fromCharCode(...bytes.subarray(at, at + 4));
  return bytes.length > 44 && tag(0) === 'RIFF' && tag(8) === 'WAVE';
}
