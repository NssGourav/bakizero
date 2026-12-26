# BakiZero

**Your UPI app says you spent ₹1,200. You really spent ₹300, and ₹900 is still owed to you.**

BakiZero is an Android app for people who share a flat. You say what happened, in Hindi, English or a mix of both, and it keeps the household account book: who owes whom, and what you really spent.

> “Maine 1,200 ka grocery liya, sab mein baant do.”
> “Rahul ne 300 bhej diye.”
> “Who still owes me money?”

Built for the Sarvam Year-End Hackathon, track: **Save More Money**.

## How it works

```
 you speak ──► Saaras (speech to text) ──► Sarvam 105B (what was meant, as JSON)
                                                      │
                         a form you check and save ◄──┘
                                    │
                    the ledger on your phone does the maths
                                    │
                  Bulbul (text to speech) reads the result back
```

The language model only suggests how to fill in a form. It never sees a balance, never does the maths and never saves anything. Every number the app shows or says comes from the ledger, and every saved entry can be undone.

| Sarvam product | Used for | Where |
|---|---|---|
| Saaras v4 | Hindi, English and mixed speech to text, with roommates' names as key terms | [`server/src/sarvam.ts`](server/src/sarvam.ts) |
| Sarvam 105B | Turning a sentence into a bill, a repayment or a question, using a JSON schema | [`server/src/intent.ts`](server/src/intent.ts) |
| Bulbul v4 flash | Reading the reply aloud in Hindi or English | [`server/src/sarvam.ts`](server/src/sarvam.ts) |

## What is in here

- `android/ledger`: the account book in plain Kotlin. Money is whole paise, entries are only ever added, and saving the same confirmation twice has no effect.
- `android/app`: the Android app, in Jetpack Compose with SQLite.
- `server`: a small Node server that holds the Sarvam key, so the key is never inside the app.
- `alert-tester`: an experiment, described below.

## Run it

You need Node 20.6 or newer, JDK 17, the Android SDK (platform 37) and a [Sarvam API key](https://indus.sarvam.ai/key-management).

```bash
cd server
npm install
cp .env.example .env     # then put your key in .env
npm run dev
```

With an Android phone connected and USB or wireless debugging on:

```bash
cd android
adb reverse tcp:8787 tcp:8787     # lets the phone reach the server on your computer
./gradlew :app:installDebug
```

Run the tests, which need no key and spend no credits:

```bash
cd server && npm test
cd android && ./gradlew :ledger:test
```

## Privacy

- Bills, balances and history stay in the app's private storage on the phone. Backups are off.
- When you speak or type a sentence, that recording or sentence and your roommates' first names go to the server and on to Sarvam. Replies that are read aloud are sent as text, and those can include a name and an amount.
- The server saves nothing and does not log what was said.
- The microphone is only on between tapping the button and tapping it again, for at most 28 seconds.

## Why it doesn't detect payments by itself

The first plan was to read UPI payment alerts. `alert-tester` is the small app we built to test that on a real phone before relying on it. On our test phone, real ₹1 and ₹10 payments to a PhonePe UPI ID produced no alert and no bank SMS that it could read, although test alerts were caught straight away. That is one phone and two payments, not proof that it never works, but it was enough to build around voice instead.

## Status

Working: setting up a flat, adding bills and repayments by typing a sentence or by hand, asking who owes what and what you spent, and undo. Speech in and out works against the live Sarvam API.

Being tested: recording with the phone's microphone.

Not built yet: asking you about old debts (“Did Rahul pay?”), unequal splits, changing the people in a flat after setup, and a hosted server.
