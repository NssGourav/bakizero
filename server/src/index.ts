import { serve } from '@hono/node-server';
import { createApp } from './app.ts';
import { Sarvam } from './sarvam.ts';

const env = process.env;
const sarvam = new Sarvam({
  apiKey: env.SARVAM_API_KEY || undefined,
  ttsModel: env.SARVAM_TTS_MODEL || 'bulbul:v4-flash',
  dailyCalls: Number(env.DAILY_SARVAM_CALLS) || 1500,
  ...(env.SARVAM_BASE_URL ? { baseUrl: env.SARVAM_BASE_URL } : {}),
});
const port = Number(env.PORT) || 8787;
// Only this computer can connect unless HOST says otherwise, so nobody else on the Wi-Fi can spend your credits.
const hostname = env.HOST || '127.0.0.1';
serve({ fetch: createApp(sarvam).fetch, port, hostname }, () => {
  console.log(`BakiZero server on http://${hostname}:${port}`);
  if (!sarvam.configured) console.warn('SARVAM_API_KEY is not set, so voice will not work.');
});
