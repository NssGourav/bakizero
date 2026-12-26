import { Hono } from 'hono';
import { bodyLimit } from 'hono/body-limit';
import { z } from 'zod';
import { toAction } from './intent.ts';
import { type Sarvam, UserFacingError } from './sarvam.ts';

/** 30 seconds of 16 kHz mono 16-bit audio, the longest clip Saaras accepts in one request. */
const MAX_AUDIO_BYTES = 30 * 16000 * 2 + 1024;

const Name = z.string().trim().min(1).max(40);
const Roommates = z.array(Name).max(15);
const Say = z.object({ text: z.string().trim().min(1).max(500), language: z.enum(['hi-IN', 'en-IN']) });
const Understand = z.object({ text: z.string().trim().min(1).max(500), roommates: Roommates });

export function createApp(sarvam: Sarvam): Hono {
  const app = new Hono();
  app.use('/v1/*', bodyLimit({
    maxSize: MAX_AUDIO_BYTES + 8 * 1024,
    onError: (c) => c.json({ error: 'That recording is too long. Keep it under 30 seconds.' }, 413),
  }));

  app.get('/health', (c) => c.json({ ok: true, voice: sarvam.configured }));

  app.post('/v1/listen', async (c) => {
    const form = await c.req.parseBody();
    const audio = form['audio'];
    const roommates = Roommates.safeParse(parse(form['roommates']));
    if (!(audio instanceof File) || !roommates.success) return c.json({ error: 'Send a recording and the roommates.' }, 400);
    const wav = new Uint8Array(await audio.arrayBuffer());
    if (!isWav(wav)) return c.json({ error: 'The recording must be a WAV file.' }, 400);
    const { transcript, language } = await sarvam.transcribe(wav, roommates.data);
    const action = toAction(await sarvam.understand(transcript, roommates.data), roommates.data);
    return c.json({ transcript, language, action });
  });

  /** The same step for typed sentences, so the app works in a noisy room. */
  app.post('/v1/understand', async (c) => {
    const body = Understand.safeParse(await c.req.json().catch(() => null));
    if (!body.success) return c.json({ error: 'Send a sentence and the roommates.' }, 400);
    const { text, roommates } = body.data;
    return c.json({ transcript: text, language: null, action: toAction(await sarvam.understand(text, roommates), roommates) });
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
