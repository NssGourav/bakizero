import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app.ts';
import { Sarvam } from '../src/sarvam.ts';

/** A stand-in for api.sarvam.ai, so these tests need no key and spend no credits. */
let fake: Server;
let baseUrl = '';
let status = 200;
let requests: { path: string; body: string }[] = [];
const reading = {
  type: 'add_repayment', amount_rupees: 300, title: '', category: 'other', paid_by: '', split: 'not_said',
  people: [], people_count: 0, from: 'Rahul', to: 'me', person: '', period: 'this_month',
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
      if (path.includes('speech-to-text')) return res.end(JSON.stringify({ request_id: '1', transcript: 'Rahul ne 300 bhej diye', language_code: 'hi-IN' }));
      if (path.includes('text-to-speech')) return res.end(JSON.stringify({ request_id: '1', audios: [Buffer.from('mp3').toString('base64')] }));
      res.end(JSON.stringify({ id: '1', object: 'chat.completion', created: 1, model: 'sarvam-105b', choices: [{ index: 0, finish_reason: 'stop', message: { role: 'assistant', content: JSON.stringify(reading) } }] }));
    });
  });
  await new Promise<void>((done) => fake.listen(0, '127.0.0.1', done));
  baseUrl = `http://127.0.0.1:${(fake.address() as AddressInfo).port}`;
});
afterAll(() => new Promise((done) => fake.close(done)));
beforeEach(() => { status = 200; requests = []; });

const app = (over: { apiKey?: string | undefined; dailyCalls?: number } = {}) =>
  createApp(new Sarvam({ apiKey: 'test-key', ttsModel: 'bulbul:v4-flash', dailyCalls: 100, baseUrl, ...over }));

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
