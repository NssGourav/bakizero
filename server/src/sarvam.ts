import { SarvamAIClient, SarvamAIError, type SarvamAI } from 'sarvamai';
import { Heard, heardSchema, prompt } from './intent.ts';
import { type DocumentKind, PAYMENTS_SCHEMA } from './payments.ts';

/** An error whose message is safe and useful to show in the app. */
export class UserFacingError extends Error {
  constructor(message: string, readonly status: 402 | 422 | 429 | 502 | 503 = 502) {
    super(message);
  }
}

export interface SarvamConfig {
  apiKey: string | undefined;
  ttsModel: string;
  dailyCalls: number;
  baseUrl?: string;
  /** How soon to first check on a document. Tests set this low. */
  pollMs?: number;
}

export const VOICES = { 'hi-IN': 'roopa_hi_narration', 'en-IN': 'simran_en_narration' } as const;
export type VoiceLanguage = keyof typeof VOICES;

const FINISHED = new Set(['completed', 'partially_completed', 'failed', 'rejected']);
const READ_LIMIT_MS = 90_000;
const pause = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

export class Sarvam {
  private readonly client: SarvamAIClient | null;
  private day = '';
  private calls = 0;

  constructor(private readonly config: SarvamConfig) {
    this.client = config.apiKey
      ? new SarvamAIClient({
          apiSubscriptionKey: config.apiKey,
          timeoutInSeconds: 30,
          maxRetries: 1,
          ...(config.baseUrl ? { baseUrl: config.baseUrl } : {}),
        })
      : null;
  }

  get configured(): boolean {
    return this.client !== null;
  }

  /** Saaras: speech to text. Names are passed as key terms so they are spelled the way the flat spells them. */
  /** `language` is given for answers to a spoken question. A lone "haan" is too short to detect a language from. */
  async transcribe(wav: Uint8Array, names: string[], language: VoiceLanguage | null = null): Promise<{ transcript: string; language: string | null }> {
    const result = await this.call((client) =>
      client.speechToText.transcribe({
        file: { data: wav, filename: 'speech.wav', contentType: 'audio/wav' },
        model: 'saaras:v4',
        mode: 'codemix',
        language_code: language ?? 'unknown',
        ...(names.length > 0 ? { keyterms: names } : {}),
      }),
    );
    const transcript = result.transcript.trim();
    if (!transcript) throw new UserFacingError('I could not hear any words. Please try again.', 422);
    return { transcript, language: language ?? result.language_code ?? null };
  }

  /** Sarvam 105B: works out what was meant. It never sees balances and never changes the ledger. */
  async understand(transcript: string, roommates: string[], bills: string[] | null = null): Promise<Heard> {
    const result = await this.call((client) =>
      client.chat.completionsV2({
        model: 'sarvam-105b',
        temperature: 0,
        reasoning_effort: 'low',
        max_tokens: 2000,
        messages: [
          { role: 'system', content: prompt(roommates, bills) },
          { role: 'user', content: `<sentence>\n${transcript}\n</sentence>` },
        ],
        response_format: { type: 'json_schema', json_schema: { name: 'heard', strict: true, schema: heardSchema(bills !== null) } },
      }),
    );
    const parsed = Heard.safeParse(parseJson(result.choices[0]?.message.content));
    if (!parsed.success) throw new UserFacingError('I did not understand that. Please say it another way.', 422);
    return parsed.data;
  }

  /** Document AI: reads the payments on a receipt or statement. It returns the raw fields for `toPayments` to check. */
  async readPayments(file: Uint8Array, kind: DocumentKind): Promise<unknown> {
    const job = await this.call((client) =>
      client.docAi.extract({
        file: [{ data: file, filename: kind.name, contentType: kind.type }],
        schema: JSON.stringify(PAYMENTS_SCHEMA),
        language: 'en-IN',
        output_format: 'json',
      }),
    );
    const giveUpAt = Date.now() + READ_LIMIT_MS;
    let wait = this.config.pollMs ?? 700;
    let status: string = job.status;
    while (!FINISHED.has(status)) {
      if (Date.now() > giveUpAt) throw new UserFacingError('That took too long to read. Try a shorter statement or a screenshot.');
      await pause(wait);
      wait = Math.min(wait * 1.3, 3000);
      status = (await this.call((client) => client.docAi.getStatus(job.job_id), { counted: false })).status;
    }
    if (status === 'failed' || status === 'rejected') throw new UserFacingError('Sarvam could not read this file. Try a clearer screenshot.', 422);
    const results = await this.call((client) => client.docAi.getResults(job.job_id), { counted: false });
    return 'result' in results ? results.result : null;
  }

  /** Bulbul: reads back a sentence the app wrote. */
  async speak(text: string, language: VoiceLanguage): Promise<Uint8Array> {
    const result = await this.call((client) =>
      client.textToSpeech.convert({
        text,
        language_code: language,
        model: this.config.ttsModel as SarvamAI.TextToSpeechModel,
        speaker: VOICES[language] as SarvamAI.TextToSpeechSpeaker,
        speech_sample_rate: 24000,
        output_audio_codec: 'mp3',
      }),
    );
    if (result.audios.length === 0) throw new UserFacingError('I could not speak the reply.');
    return Buffer.concat(result.audios.map((audio) => Buffer.from(audio, 'base64')));
  }

  private async call<T>(run: (client: SarvamAIClient) => PromiseLike<T>, { counted = true } = {}): Promise<T> {
    if (!this.client) throw new UserFacingError('Sarvam is not set up yet: the server has no key.', 503);
    const today = new Date().toISOString().slice(0, 10);
    if (today !== this.day) [this.day, this.calls] = [today, 0];
    if (counted && this.calls >= this.config.dailyCalls) throw new UserFacingError('BakiZero has reached its limit for today.', 429);
    if (counted) this.calls += 1;
    try {
      return await run(this.client);
    } catch (error) {
      if (!(error instanceof SarvamAIError)) throw error;
      // The status only: a response body could repeat what someone said.
      console.error('Sarvam request failed with status', error.statusCode ?? 'none');
      if (error.statusCode === 402) throw new UserFacingError('The Sarvam account is out of credits.', 402);
      if (error.statusCode === 401 || error.statusCode === 403) throw new UserFacingError('Sarvam did not accept the API key.', 503);
      if (error.statusCode === 429) throw new UserFacingError('Sarvam is busy. Please try again in a minute.', 429);
      throw new UserFacingError('Sarvam could not process this. Please try again.');
    }
  }
}

function parseJson(content: unknown): unknown {
  if (typeof content !== 'string') return null;
  try {
    return JSON.parse(content.slice(content.indexOf('{'), content.lastIndexOf('}') + 1));
  } catch {
    return null;
  }
}
