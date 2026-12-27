# BakiZero

**Your UPI app says you spent ₹1,200. You really spent ₹300, and ₹900 is still owed to you.**

BakiZero is an Android app for people who share a flat. It finds the payments your roommates send you, matches each one to what they owe, and asks you to confirm, out loud if you like. Then it shows who still owes what, and what you really spent.

> **BakiZero:** “Rahul ने ₹300 भेजे। Groceries के लिए?”
> **You:** “Haan.”
> **BakiZero:** Rahul is square.

Built for the Sarvam Year-End Hackathon, track: **Save More Money**.

**[Watch the demo](https://cdn.jsdelivr.net/gh/NssGourav/bakizero@51002b0/demo/BakiZero-demo.mp4)** (84 seconds). It was recorded on an Android emulator with made-up payments, and the voice answering is a computer voice.

## How it works

```
 payment alert ─────────► read on the phone ──────┐
 shared screenshot ──┐                            ├──► payments to check
 PDF statement ──────┴──► Sarvam Document AI ─────┘           │
                                              matched to a roommate and a bill
                                                              │
              Bulbul asks ──► you answer ──► Saaras + Sarvam 105B, or just tap Save
                                                              │
                                    the ledger on your phone does the maths
```

There are three ways to find a payment, because no single one is enough:

| Way in | What you do | Good for |
|---|---|---|
| **Alerts** | Turn on once | PhonePe, Google Pay, Paytm, BHIM, SBI's apps and bank messages, when they send an alert |
| **Screenshot** | Share it to BakiZero | The “payment done” picture a roommate sends, from any UPI app |
| **Statement** | Add a PDF or screenshot | Everything the first two missed |

A found payment is only evidence. Nothing goes in the book until you confirm it. The same payment found twice is recognised by its UPI reference number. If there is no reference, BakiZero points out the likely repeat and lets you decide.

A roommate's own screenshot says “paid to” *you*. BakiZero asks whose receipt it is the first time, remembers your name, and from then on counts it as money coming in.

You can also just say what happened: “Maine 1,200 ka grocery liya, sab mein baant do.” or “Who still owes me money?”

| Sarvam product | Used for | Where |
|---|---|---|
| Document AI | Reading every payment on a screenshot or statement into fixed fields | [`server/src/payments.ts`](server/src/payments.ts) |
| Bulbul v4 flash | Asking about a payment and reading replies aloud, in Hindi or English | [`server/src/sarvam.ts`](server/src/sarvam.ts) |
| Saaras v4 | Hindi, English and mixed speech to text, with roommates' names as key terms | [`server/src/sarvam.ts`](server/src/sarvam.ts) |
| Sarvam 105B | Understanding the answer, or turning a sentence into a bill, a repayment or a question | [`server/src/intent.ts`](server/src/intent.ts) |

The models only read, speak and suggest. They never do the maths and never save anything. Every number the app shows or says comes from the ledger, and every saved entry can be undone.

## What is in here

- `android/ledger`: the account book, the payment inbox and the alert reader, in plain Kotlin. Money is whole paise, entries are only ever added, and saving the same confirmation twice has no effect.
- `android/app`: the Android app, in Jetpack Compose with SQLite.
- `server`: a small Node server that holds the Sarvam key, so the key is never inside the app.
- `alert-tester`: the small app we used to test payment alerts on a real phone, described below.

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

To try alerts without real money, turn on alerts in the app and post a pretend one. Debug builds accept these, release builds do not.

```bash
adb shell "cmd notification post -t 'Payment received' pretend 'Rahul Sharma sent you ₹300'"
```

Run the tests, which need no key and spend no credits:

```bash
cd server && npm test
cd android && ./gradlew :ledger:test
```

## Privacy

- Bills, balances and history stay in the app's private storage on the phone. Backups are off.
- **Alerts** are read on the phone and never sent. Android hands over every notification once access is on, so BakiZero checks which app sent it first and drops the rest unread. Only the amount, direction, name and reference are kept, never the alert's text.
- **Screenshots and statements** go to the server and on to Sarvam, and only after you agree. The app names the file and asks again for every one, because a bank statement shows all your payments. Sarvam keeps files for up to 45 days by default. Pictures are saved again before sending, which drops hidden details such as location.
- **Voice:** the recording or typed sentence, your roommates' first names and, while asking about a payment, the names of open bills go to the server and on to Sarvam. Text to be read aloud is sent too, and can include a name and an amount.
- A payment you skip loses its name and note. Only enough is kept to recognise it if it turns up again.
- The server saves nothing and does not log what was said or sent.
- The microphone is only on while the app says it is listening, for at most 28 seconds.

## Why alerts are not enough

Reading alerts was the first plan, so we built `alert-tester` to try it on a real phone. Pretend alerts were caught in under a second. Real ₹1 and ₹10 payments to a PhonePe UPI ID produced no alert and no bank SMS at all on that phone. That is one phone and two payments, not proof that alerts never work, but an app that quietly misses payments is worse than none. So alerts are a bonus, and screenshots and statements catch what they miss.

## Status

Working: finding payments from screenshots, statements and alerts, matching them to roommates and bills, catching repeats, adding bills and repayments by sentence or by hand, asking who owes what, and undo. This was tested on an emulator with made-up receipts, statements and pretend alerts. Sarvam's part was tested against the live API.

Being tested: real receipts and statements, and the microphone on a real phone.

Not built yet: asking you about old debts (“Did Rahul pay?”), unequal splits, changing the people in a flat after setup, and a hosted server.
