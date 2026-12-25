# ApnaCall

**A voice helper that lets older parents in India answer their family's WhatsApp messages just by talking, in their own language.**

Built for the **Sarvam Year-End Hackathon 2026**, track **Call Family More**.

Many parents and grandparents get messages from their children every day but find typing, small buttons and English hard. So the messages sit unread and the calls get fewer. ApnaCall reads each family message aloud in Hindi (or their language), listens to their spoken answer, reads the reply back, and sends it only after they say yes.

## How it works

```
Family message on WhatsApp
        │  (Android notification, family allowlist only)
        ▼
Sarvam Translate / Mayura ── translate to the elder's language, if needed
        ▼
Bulbul ── read it aloud: "माँ का संदेश आया है…"
        ▼
Elder taps the big button and speaks
        ▼
Saaras ── speech to text, language auto-detected
        ▼
Sarvam 105B ── decides what they want (tool calls: reply / read again / answer)
        ▼
Bulbul ── reads the reply back: "माँ को यह भेजूँ? …"
        ▼
Elder taps ✅ yes → sent through WhatsApp's own Reply action
```

## Sarvam products used

| Product | Used for | Code |
|---|---|---|
| **Saaras** (`saaras:v4`) | Understanding what the elder says, in any Indian language | [`SarvamClient.transcribe`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java) |
| **Bulbul** (`bulbul:v3`) | Reading messages and confirmations aloud, a little slower than normal | [`SarvamClient.speak`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java) |
| **Sarvam 105B** (`sarvam-105b`) | Turning speech into one safe action, using tool calling | [`Assistant`](app/src/main/java/dev/daksh/apnacall/Assistant.java) |
| **Sarvam Translate** (`sarvam-translate:v1`) | Translating English and Hinglish (Hindi typed in English letters) family messages into plain Hindi | [`SarvamClient.translate`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java) |
| **Mayura** (`mayura:v1`) | Translating messages in other Indian scripts, with automatic language detection | [`SarvamClient.translate`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java) |

## Safety by design

- **Family only.** ApnaCall ignores every notification except one-to-one WhatsApp chats from names on the family list. Group chats and strangers are never read or stored.
- **Nothing is sent without a yes.** Every reply is read back aloud and shown on screen, and only goes out when the elder taps "हाँ, भेजो".
- **No server, no storage.** Messages stay in memory on the phone. The app talks only to Sarvam's API, using the family's own API key.
- **Uses WhatsApp's own Reply button**, the same one in the notification. No accessibility hacks and no WhatsApp automation.

## Setup

You need an Android phone (Android 11+) with WhatsApp or WhatsApp Business, and a Sarvam API key from [Indus](https://indus.sarvam.ai).

1. **Build** (needs JDK 17+ and the Android SDK):
   ```bash
   git clone https://github.com/daksh1403/ApnaCall.git
   cd ApnaCall
   echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties   # your Android SDK path
   ./gradlew testDebugUnitTest assembleDebug
   ```
2. **Install** on the phone: `adb install app/build/outputs/apk/debug/app-debug.apk`
3. **Open ApnaCall** and fill in Setup at the bottom:
   - your Sarvam API key,
   - family names exactly as saved in WhatsApp, comma separated (e.g. `Mom, Papa`),
   - language code (default `hi-IN`).
   Tap **Save**, then **Turn on notification access** and allow ApnaCall.
4. Tap **Test voice**. You should hear Bulbul say hello.
5. Send a WhatsApp message from a family member's phone. ApnaCall reads it aloud. Tap **🎤 बोलिए**, say your reply, tap again, and confirm.

### Check the Sarvam APIs from a terminal

```bash
SARVAM_API_KEY=your_key scripts/smoke.sh
```

This calls Sarvam Translate, Bulbul, Saaras and Sarvam 105B once each and prints how long each step took.

## Status

- [x] Day 1: family notification reader, Sarvam client (Saaras, Bulbul, Sarvam 105B, Mayura), voice loop with spoken confirmation, unit tests
- [x] Live API check: all calls work; measured on 25 Dec 2026: Saaras 443 ms, Sarvam 105B 645 ms, Bulbul 1229 ms, Sarvam Translate 731 ms. Speak-to-confirmation takes about 2.3 s
- [x] 10 Indian languages: Hindi, Bengali, Gujarati, Kannada, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu (plus English), chosen from a list in setup. Saaras hears them, Bulbul speaks them, and the app's own phrases were translated with Sarvam Translate (`scripts/gen_phrases.py`)
- [ ] Tested end to end with a real parent
- [ ] Video-call handoff ("call my son")
- [ ] Demo video

## Project layout

```
app/src/main/java/dev/daksh/apnacall/
  SarvamClient.java   Saaras, Bulbul, Sarvam 105B, Sarvam Translate and Mayura over plain HTTP
  Phrases.java        What the app says, by language
  PhraseTable.java    Generated phrases for 9 more Indian languages
  Assistant.java      Sarvam 105B prompt + tools, turns speech into a decision
  FamilyListener.java WhatsApp notification reader (family allowlist only)
  MainActivity.java   the big-button screen and the confirm-before-send flow
  Family.java, Script.java, Wav.java, Phrases.java, Recorder.java, Speaker.java
app/src/test/...      unit tests for the allowlist, script check, WAV and tool-call parsing
scripts/smoke.sh      one-shot latency check of every Sarvam API used
scripts/gen_phrases.py  regenerates PhraseTable.java with Sarvam Translate
```

## License

MIT
