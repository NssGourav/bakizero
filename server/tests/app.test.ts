import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app.ts';
import { Sarvam } from '../src/sarvam.ts';

/** A stand-in for api.sarvam.ai, so these tests need no key and spend no credits. */
let fake: Server;
let baseUrl = '';
let status = 200;
let jobStatus = 'completed';
let polls = 0;
let requests: { path: string; body: string }[] = [];
const reading = {
  type: 'add_repayment', amount_rupees: 300, title: '', category: 'other', paid_by: '', split: 'not_said',
  people: [], people_count: 0, from: 'Rahul', to: 'me', person: '', bill: '', period: 'this_month',
};

beforeAll(async () => {
  fake = createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on('data', (chunk: Buffer) => chunks.push(chunk));
    req.on('end', () => {
      const path = req.url ?? '';
      requests.push({ path, body: Buffer.concat(chunks).toString('latin1') });
      res.setHeader('content-type', 'application/json');
      res.statusCode = status;
      if (status !== 200) return res.end(JSON.stringify({ error: { message: 'private detail' } }));
      if (path.endsWith('/extract')) return res.end(JSON.stringify({ job_id: 'j1', status: 'pending' }));
      if (path.endsWith('/status')) return res.end(JSON.stringify({ job_id: 'j1', status: ++polls < 3 ? 'running' : jobStatus, usage: { pages_total: 1, pages_processed: 1 } }));
      if (path.includes('/results')) return res.end(JSON.stringify({ job_id: 'j1', result: { payments: [{ status: 'successful', direction: 'received', amount: 300, other_person: 'Rahul Sharma', note: 'sabzi', date: '2026-12-26', time: '20:39', reference: '123456789012' }, { status: 'failed', direction: 'received', amount: 5 }] } }));
      if (path.includes('speech-to-text')) return res.end(JSON.stringify({ request_id: '1', transcript: 'Rahul ne 300 bhej diye', language_code: 'hi-IN' }));
      if (path.includes('text-to-speech')) return res.end(JSON.stringify({ request_id: '1', audios: [Buffer.from('mp3').toString('base64')] }));
      res.end(JSON.stringify({ id: '1', object: 'chat.completion', created: 1, model: 'sarvam-105b', choices: [{ index: 0, finish_reason: 'stop', message: { role: 'assistant', content: JSON.stringify(reading) } }] }));
    });
  });
  await new Promise<void>((done) => fake.listen(0, '127.0.0.1', done));
  baseUrl = `http://127.0.0.1:${(fake.address() as AddressInfo).port}`;
});
afterAll(() => new Promise((done) => fake.close(done)));
beforeEach(() => { status = 200; jobStatus = 'completed'; polls = 0; requests = []; });

const app = (over: { apiKey?: string | undefined; dailyCalls?: number } = {}) =>
  createApp(new Sarvam({ apiKey: 'test-key', ttsModel: 'bulbul:v4-flash', dailyCalls: 100, baseUrl, pollMs: 1, ...over }));

function recording(bytes = 3200, header = 'RIFF0000WAVE'): FormData {
  const data = new Uint8Array(44 + bytes);
  data.set(new TextEncoder().encode(header));
  const form = new FormData();
  form.set('audio', new File([data], 'speech.wav', { type: 'audio/wav' }));
  form.set('roommates', JSON.stringify(['Rahul', 'Aman']));
  return form;
}
const json = (body: unknown) => ({ method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });

describe('server', () => {
  it('turns a recording into an action', async () => {
    const res = await app().request('/v1/listen', { method: 'POST', body: recording() });
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({
      transcript: 'Rahul ne 300 bhej diye', language: 'hi-IN',
      action: { type: 'add_repayment', amountPaise: 30000, from: 'Rahul', to: 'me', problems: [] },
    });
    expect(requests).toHaveLength(2);
    expect(requests[0]?.body).toContain('saaras:v4');
    expect(requests[1]?.body).toContain('sarvam-105b');
  });
  it('understands a typed sentence without speech', async () => {
    const res = await app().request('/v1/understand', json({ text: 'Rahul ne 300 bhej diye', roommates: ['Rahul'] }));
    expect(res.status).toBe(200);
    expect(requests).toHaveLength(1);
  });
  it('returns speech', async () => {
    const res = await app().request('/v1/say', json({ text: 'Ho gaya', language: 'hi-IN' }));
    expect(res.headers.get('content-type')).toBe('audio/mpeg');
    expect(await res.text()).toBe('mp3');
  });
  it('refuses files that are not WAV and clips over 30 seconds', async () => {
    expect((await app().request('/v1/listen', { method: 'POST', body: recording(3200, 'NOPE') })).status).toBe(400);
    expect((await app().request('/v1/listen', { method: 'POST', body: recording(1_100_000) })).status).toBe(413);
    expect(requests).toHaveLength(0);
  });
  it('settles a typed yes without a model call, but only while asking', async () => {
    const say = (bills?: string[]) => app().request('/v1/understand', json({ text: 'haan', roommates: ['Rahul'], ...(bills ? { bills } : {}) }));
    expect(await (await say([])).json()).toMatchObject({ action: { type: 'yes' } });
    expect(requests).toHaveLength(0);
    await say();
    expect(requests).toHaveLength(1);
  });
  it('listens for an answer in the language the question was asked in', async () => {
    const send = (language?: string) => {
      const form = recording();
      form.set('bills', JSON.stringify(['Wi-Fi']));
      if (language) form.set('language', language);
      return app().request('/v1/listen', { method: 'POST', body: form });
    };
    const heardAs = () => /name="language_code"\r\n\r\n([\w-]+)/.exec(requests.find((r) => r.path.includes('speech-to-text'))!.body)?.[1];
    await send('hi-IN');
    expect(heardAs()).toBe('hi-IN');
    requests = [];
    await send();
    expect(heardAs()).toBe('unknown');
    expect((await send('xx')).status).toBe(400);
  });
  const PNG = [0x89, 0x50, 0x4e, 0x47, 0, 0];
  const upload = (bytes: number[] | string) => {
    const form = new FormData();
    form.set('file', new File([typeof bytes === 'string' ? bytes : new Uint8Array(bytes)], 'x'));
    return { method: 'POST', body: form };
  };
  it('waits for a receipt to be read and leaves out failed payments', async () => {
    const res = await app().request('/v1/payments', upload(PNG));
    expect(await res.json()).toEqual({
      payments: [{ direction: 'IN', amountPaise: 30000, who: 'Rahul Sharma', owner: null, note: 'sabzi', date: '2026-12-26', time: '20:39', reference: '123456789012' }],
      skipped: 1,
    });
  });
  it('counts one document as one call, however often it checks', async () => {
    const limited = app({ dailyCalls: 1 });
    expect((await limited.request('/v1/payments', upload(PNG))).status).toBe(200);
    expect((await limited.request('/v1/payments', upload(PNG))).status).toBe(429);
  });
  it('explains unreadable, locked and unsupported files', async () => {
    jobStatus = 'failed';
    expect((await app().request('/v1/payments', upload(PNG))).status).toBe(422);
    requests = [];
    expect((await app().request('/v1/payments', upload('%PDF-1.7 /Encrypt 5 0 R'))).status).toBe(422);
    expect((await app().request('/v1/payments', upload('hello'))).status).toBe(400);
    expect(requests).toHaveLength(0);
  });
  it('explains a missing key', async () => {
    const res = await app({ apiKey: undefined }).request('/v1/say', json({ text: 'Hi', language: 'en-IN' }));
    expect(res.status).toBe(503);
    expect(await (await app({ apiKey: undefined }).request('/health')).json()).toEqual({ ok: true, voice: false });
  });
  it('maps Sarvam errors without leaking their details', async () => {
    for (const [from, to] of [[402, 402], [403, 503], [400, 502]] as const) {
      status = from;
      const res = await app().request('/v1/say', json({ text: 'Hi', language: 'en-IN' }));
      expect(res.status).toBe(to);
      expect(await res.text()).not.toContain('private detail');
    }
  });
  it('stops at the daily limit', async () => {
    const limited = app({ dailyCalls: 1 });
    expect((await limited.request('/v1/say', json({ text: 'Hi', language: 'en-IN' }))).status).toBe(200);
    expect((await limited.request('/v1/say', json({ text: 'Hi', language: 'en-IN' }))).status).toBe(429);
  });
});
