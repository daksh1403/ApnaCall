# ApnaCall

**A voice helper that lets older parents in India answer their family's WhatsApp messages just by talking, in their own language.**

Built for the **Sarvam Year-End Hackathon 2026**, track **Call Family More**.

**[⬇ Download the Android app (APK)](https://github.com/daksh1403/ApnaCall/releases/latest)** · Android 11 or newer · bring your own Sarvam API key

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
Sarvam 105B ── decides what they want (tool calls: reply / read again / call)
        ▼
Bulbul ── reads the reply back: "माँ को यह भेजूँ? …"
        ▼
Elder taps ✅ yes → sent through WhatsApp's own Reply action
```

### Calling, not just messaging

The track is *Call Family More*, so ApnaCall also helps parents pick up the phone:

- **Say it:** "राहुल को फ़ोन लगाओ" or "Mom se baat karao". Sarvam 105B picks who to call from the family list, ApnaCall asks "Rahul को कॉल करूँ?", and after the ✅ it starts a **WhatsApp voice call** (or a normal phone call if that person has no WhatsApp).
- **Tap it:** a big 📞 button for each family member on the main screen.
- **A gentle nudge:** after reading a message, if it has been 2 or more days since ApnaCall last called that person, it says "Mom से बात किए 3 दिन हो गए। Mom को कॉल करूँ?", at most once a day.

In a live test of 12 spoken requests in Hindi and Hinglish, Sarvam 105B chose the right action in 11, in about 0.4 s each. The one miss ("tell him to call me") becomes a call that still waits for the elder's yes.

### Reading paper aloud

Families send photos too: a prescription, an electricity bill, a school notice. Many parents cannot read the small print, or it is in English. ApnaCall reads it to them:

- **Read a document:** take a photo with the camera, or **choose a photo** already on the phone, or **share** a photo from WhatsApp to ApnaCall.
- **Sarvam Document AI** (Sarvam Vision) reads the writing, printed or handwritten, in English or any Indian language.
- **Sarvam 105B** pulls out only the facts, as JSON: what kind of paper it is, who it is from, and each medicine with its dose and instructions. Then it checks each medicine name on its own: is this a real medicine, or misread handwriting?
- **ApnaCall writes the sentences in code** ([`Paper`](app/src/main/java/dev/daksh/apnacall/Paper.java)), so nothing is said that is not on the paper. Short forms are said in plain words (OD is once a day, 10/7 is 10 days, 3/12 is 3 months). A name or date that is not written on the paper word for word is left out. A medicine name that looks misread is never spoken: ApnaCall says it is hard to read and asks the parent to check with the doctor or the chemist.
- **Sarvam Translate** turns the sentences into the parent's language, and **Bulbul** speaks them.
- **Send it to the family:** after reading, ApnaCall asks "Mom को यह फ़ोटो WhatsApp पर भेजूँ?". On a yes it opens that person's WhatsApp chat with the photo and what was read out as the caption, so a son or daughter can check the prescription too. The parent still taps WhatsApp's own send button ([`Share`](app/src/main/java/dev/daksh/apnacall/Share.java)).

**Why it works this way.** On 28 Dec 2026 we tried it on three real handwritten prescriptions from Wikimedia Commons (one in English, two in Spanish). When Sarvam 105B wrote the explanation freely, it read a misread medicine name aloud as if it were real, and once added "one capsule a day" when no such instruction was written. With facts first and sentences in code, all three came out right on repeated runs, in English, Hindi and Tamil: the English prescription became "once a day, for 10 days" and "for 3 months"; a misread name became "the medicine names are hard to read, please check with the doctor or the chemist". It takes about 1–2 s after Document AI.

## Sarvam products used

| Product | Used for | Code |
|---|---|---|
| **Saaras** (`saaras:v4`) | Understanding what the elder says, in any Indian language | [`SarvamClient.transcribe`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java) |
| **Bulbul** (`bulbul:v3`) | Reading messages and confirmations aloud, a little slower than normal | [`SarvamClient.speak`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java) |
| **Sarvam 105B** (`sarvam-105b`) | Turning speech into one safe action (reply, read again or call someone), using tool calling; pulling the facts out of a photographed paper and checking each medicine name | [`Assistant`](app/src/main/java/dev/daksh/apnacall/Assistant.java) |
| **Sarvam Translate** (`sarvam-translate:v1`) | Translating English and Hinglish (Hindi typed in English letters) family messages into plain Hindi; turning what ApnaCall says about a photographed paper into the parent's language | [`SarvamClient.translate`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java) |
| **Mayura** (`mayura:v1`) | Translating messages in other Indian scripts, with automatic language detection | [`SarvamClient.translate`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java) |
| **Document AI** (`sarvam-vision-v1`, Parse) | Reading the writing in a photo of a prescription, bill or letter | [`SarvamClient.readDocument`](app/src/main/java/dev/daksh/apnacall/SarvamClient.java), [`Reader`](app/src/main/java/dev/daksh/apnacall/Reader.java) |

## Safety by design

- **Family only.** ApnaCall ignores every notification except one-to-one WhatsApp chats from names on the family list. Group chats and strangers are never read or stored.
- **Nothing is sent without a yes.** Every reply is read back aloud and shown on screen, and only goes out when the elder taps "हाँ, भेजो". A call asked for by voice also waits for "हाँ, कॉल करो".
- **Calls only go to family.** The person to call must be on the family list; the model cannot pick anyone else. Contacts are read on the phone only, to find the number.
- **Papers are read, not judged.** For a prescription or bill, ApnaCall says only what is written: the exact medicines, doses and amounts, and no medical or money advice. A medicine name that may be misread is never spoken. The photo is kept only in the app's private cache.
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
5. Send a WhatsApp message from a family member's phone. ApnaCall reads it aloud. Tap **बोलिए** (the big mic button), say your reply, tap again, and confirm. Tap the message card to hear it again.

### Check the Sarvam APIs from a terminal

```bash
SARVAM_API_KEY=your_key scripts/smoke.sh
```

This calls Sarvam Translate, Bulbul, Saaras and Sarvam 105B once each and prints how long each step took.

## Status

- [x] Day 1: family notification reader, Sarvam client (Saaras, Bulbul, Sarvam 105B, Mayura), voice loop with spoken confirmation, unit tests
- [x] Live API check: all calls work; measured on 25 Dec 2026: Saaras 443 ms, Sarvam 105B 645 ms, Bulbul 1229 ms, Sarvam Translate 731 ms. Speak-to-confirmation takes about 2.3 s
- [x] 10 Indian languages: Hindi, Bengali, Gujarati, Kannada, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu (plus English), chosen from a list in setup. Saaras hears them, Bulbul speaks them, and the app's own phrases were translated with Sarvam Translate (`scripts/gen_phrases.py`)
- [x] Day 3: a new, calmer screen (big type, drawn icons instead of emoji, one big talk button that turns red while listening, Yes and No side by side, a row per family member, setup folded away) and reading paper aloud with Document AI. On the phone: Document AI 1.5 s, Sarvam 105B explanation 0.4 s
- [x] Day 4: tap the message card to hear it again. ApnaCall keeps the last thing it read out (a message or a paper) and replays it at once, with no new Sarvam request
- [x] Day 5: prescriptions read safely. Facts first, sentences in code, every medicine name checked, tested on three real handwritten prescriptions
- [x] Send a paper to the family: after a paper is read, one yes opens the family member's WhatsApp chat with the photo and its summary
- [ ] Tested end to end with a real parent
- [ ] Video-call handoff ("call my son")
- [ ] Demo video

## Project layout

```
app/src/main/java/dev/daksh/apnacall/
  SarvamClient.java   Saaras, Bulbul, Sarvam 105B, Sarvam Translate, Mayura and Document AI over plain HTTP
  Reader.java         Sarvam 105B prompt that explains a photographed paper
  Photo.java, PhotoProvider.java  camera, gallery and shared photos, shrunk and turned upright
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
