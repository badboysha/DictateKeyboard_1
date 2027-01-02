# Privacy Policy for Dictate Keyboard

**Effective date:** 31 August 2026
**Last updated:** 1 January 2027

This Privacy Policy explains how **Dictate Keyboard** (the "App", application ID
`net.devemperor.dictate`) handles your information. The App is developed and
maintained by **Jannis Zahn**, trading as DevEmperor (the "Developer", "we",
"us"), Talstraße 84, 35625 Hüttenberg, Germany — the data controller for the
limited purposes described below.

If you have any questions about this policy, contact us at
**contact@devemperor.net**.

---

## 0. We are not involved

Dictate Keyboard turns your speech into text. You bring your own API key for a
provider you choose, or you use on-device recognition. Your audio goes from your
phone straight to that provider, or never leaves the phone. We operate no server
in that path, receive nothing, and store nothing about you.

---

## 1. Summary (the short version)

- **We do not receive any of your data.** No backend in your path, no database
  about you, no analytics.
- Dictate Keyboard is a voice-to-text keyboard. To turn your speech into text it
  sends the audio you record to an **AI provider that you choose and configure**
  (for example OpenAI, Groq, or a self-hosted server). That transfer happens
  **directly from your device to that provider** — it never passes through us.
- **On-device recognition is available** and needs no network connection and no
  provider at all.
- Your API keys, prompts, and settings are stored **only on your device**. The
  one exception is Android's own backup, if you use it, where they are
  end-to-end encrypted (section 2.6).
- The App contains **no advertising, no tracking, no telemetry, and no
  crash-reporting SDKs**.
- As a keyboard, the App **does not log your keystrokes or collect what you type**
  in other apps. It only processes audio that you explicitly record by pressing
  the dictation button.
- **All of this can be checked.** The App is open source and readable in
  full — see section 7.

---

## 2. What information the App processes

### 2.1 Voice recordings
When you start a dictation, the App records audio using your device microphone.
The recording is written to a temporary, app-private cache file on your device
and is **deleted automatically** once the transcription completes. To produce a
transcript, this audio is uploaded to the transcription provider you have
selected — or processed entirely on your device if you use on-device
recognition.

If you enable the "resend / retry" convenience feature, the most recent recording
may be kept temporarily so it can be sent again; it is deleted when you start a
new dictation, when you clear it, or when the App removes it.

### 2.2 Text you transcribe or reword
The transcribed text — and, if you use the rewording / AI-formatting feature, the
text you ask the App to rephrase — is sent to the AI provider you have configured
so the requested result can be returned. The provider returns the text to your
device, where it is inserted into the field you are typing in.

### 2.3 Dictation history
The App keeps a history of your dictations **on your device** so you can
re-insert, review or re-transcribe them. It is **on by default** and holds the
most recent entries (50 unless you change it), which you can search, pin and
delete individually or all at once in the App's settings.

- **Transcripts** are stored in an app-private database on your device.
- **The source audio is not kept** unless you switch that on separately; it is
  **off by default**. Failed transcriptions are an exception: their audio is kept
  so the attempt can be repeated, and is removed with the entry.
- **Nothing is recorded in password fields or in incognito mode**, whether you
  dictate with the keyboard, the floating button or Dictate's voice input. One
  case cannot be told apart: when another app asks Android's speech recognition
  for text, it does not say what the text is for, so such a request is kept like
  any other dictation.
- None of this is uploaded anywhere. It exists only on your device and is deleted
  when you clear the history or uninstall the App.

### 2.4 API keys and provider configuration
To use a provider, you enter your own API key (or, for a local/self-hosted server
such as Ollama, a base URL). These credentials and provider settings are stored
**locally on your device** in the App's private storage. They are sent **only** to
the corresponding provider's API to authenticate your own requests, and are
**never** transmitted to the Developer. The one other place they can be is
Android's own backup, if you use it (section 2.6).

### 2.5 Prompts and settings
Custom rewording prompts, style settings, language preferences, and other
configuration are stored **locally on your device** (in an app-private settings
store and a local SQLite database). They are not uploaded anywhere except as part
of a request to your chosen provider when relevant (e.g. a prompt you send for
rewording).

### 2.6 Android's own backup
If the backup built into Android is switched on for your phone — the backup to
your Google account, or a transfer to a new phone — it includes the App's
settings, so that a new phone starts where the old one left off. That covers
your API keys, the proxy password, your prompts and settings, your personal dictionary and the keyboard's
own files.

- On Android 12 and later, the App takes part in the backup to your Google
  account **only when that backup is end-to-end encrypted** with your screen
  lock, which means Google cannot read it.
- Your **dictation history, its audio and the clipboard are never part of it.**
- This backup is Android's, not ours, and we never receive it. You can switch it
  off in Android's settings. The App's own "Back up & Restore" lets you choose to
  leave the credentials out of a file you make yourself.

### 2.7 The floating dictation button
The floating button is **optional and off until you switch it on**. It works
through an Android accessibility service, the one kind of permission that lets
an app see what is on the screen, so this section says exactly what Dictate does
with it:

- It finds the text field you are in, and whether that field is a password
  field.
- It inserts your dictation into that field.
- It reads the text of that field when you apply a prompt to it.
- It notes which app is in front, so the button appears and stays out of the way
  as you set it up.

It does not read anything else on the screen and does not record your typing.
Nothing it reads is stored, and nothing leaves your device except text that you
ask a prompt to reword, which goes to your chosen provider like any other
rewording. You can switch the service off at any time in Android's accessibility
settings.

### 2.8 Scanning and translating text
**Scan text** reads printed text from a photo you take or pick, and **the
translate bar** translates what you type. Both run entirely on your phone. The
photo and the text are never uploaded. The translation models are downloaded once,
when you ask for a language (section 3.4).

Scan text uses Google's ML Kit library, which on its own reports usage statistics
about the feature to Google. The App switches that reporting off.

---

## 3. Third-party services you choose

### 3.1 AI providers
To perform transcription and rewording, the App acts as a client to an
OpenAI-compatible API **that you select and authenticate with your own account**.
When you use such a feature, your audio and/or text is processed by that provider
under **their** privacy policy and terms — they act as independent data
controllers, not on our behalf. We have no access to, and no control over, the
data you send them or what they do with it.

Built-in providers the App can be configured to use include:

| Provider | Privacy policy |
| --- | --- |
| OpenAI | https://openai.com/policies/privacy-policy |
| Groq | https://groq.com/privacy-policy/ |
| OpenRouter | https://openrouter.ai/privacy |
| Google Gemini | https://policies.google.com/privacy and the Gemini API terms, https://ai.google.dev/gemini-api/terms |
| Together AI | https://www.together.ai/privacy |
| DeepInfra | https://deepinfra.com/privacy |
| Mistral AI | https://mistral.ai/terms/#privacy-policy |
| Scaleway | https://www.scaleway.com/en/privacy-policy/ |
| OVHcloud | https://www.ovhcloud.com/en-ie/personal-data-protection/ |
| xAI (Grok) | https://x.ai/legal/privacy-policy |
| DeepSeek | https://cdn.deepseek.com/policies/en-US/deepseek-privacy-policy.html |
| SiliconFlow | https://docs.siliconflow.cn/cn/legals/privacy-policy (in Chinese) |
| Anthropic | https://www.anthropic.com/legal/privacy |
| Deepgram | https://deepgram.com/privacy |
| AssemblyAI | https://www.assemblyai.com/legal/privacy-policy |
| ElevenLabs | https://elevenlabs.io/privacy |
| Soniox | https://soniox.com/privacy |
| Microsoft Azure Speech | https://privacy.microsoft.com/privacystatement |
| Ollama (local) | Runs on your own device/server — no third party involved |
| On-device recognition | Runs entirely on your phone — no third party involved |

A few of them differ in ways worth knowing before you choose:

- **Google Gemini:** under Google's free tier, Google may use what you send to
  improve its products, and human reviewers may read it. Under its paid tier it
  does not. Which tier applies depends on your Google account, not on the App.
- **SiliconFlow** is operated in mainland China, and what you send to it is
  processed there.
- **Scaleway and OVHcloud** are European providers and process in the EU.
  **Soniox** and **OpenRouter** offer EU regions, which you can choose in the App.
- **Microsoft Azure Speech** uses your own Speech resource: the audio goes to the
  address and the Azure region of the resource you enter.

You may also configure a **custom OpenAI-compatible endpoint**. If you do, your
data is sent to whichever server you specify, and you are responsible for that
server's data handling.

**Please review the privacy policy of any provider before you use it.** Because
the data is sent with your own API key, the provider may retain or process it
according to your account terms with them (for example, to deliver the service or
for abuse monitoring).

### 3.2 GIF search
If you use the GIF panel, the search terms you type there are sent to **KLIPY**
(https://klipy.com/privacy-policy) to fetch results, using an API key you supply
yourself. The feature is unavailable until you configure that key, and nothing is
sent to KLIPY unless you open the panel and search.

### 3.3 Downloads from GitHub and Hugging Face
Some files the App needs are too large to ship inside it. It downloads them from
the releases of its own repository on **GitHub** (a Microsoft company), and
TinyASR speech packs from **Hugging Face** (Hugging Face, Inc.):

- on-device recognition models and offline translation models, when you tap to
  download one;
- the word lists for swipe typing and suggestions, and the Chinese Pinyin pack,
  when you add a keyboard language or first type in it;
- the community prompt library, each time you open it.

These are plain file downloads. Nothing about you, your dictations or your typing
is sent with them. As with any download, GitHub and Hugging Face see your IP
address and which file was requested. See
https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement
and https://huggingface.co/privacy.


## 4. Permissions and why they are used

| Permission | Purpose |
| --- | --- |
| `RECORD_AUDIO` | To capture your voice when you press the dictation button. |
| `INTERNET` | To send audio/text to the AI provider you configured and receive the result. |
| `MODIFY_AUDIO_SETTINGS` / `BLUETOOTH` | To route recording correctly, including through Bluetooth headsets. |
| `VIBRATE` | Optional haptic feedback. |
| `POST_NOTIFICATIONS` | To show status notifications (e.g. transcription progress) on Android 13+. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MICROPHONE` | To keep recording while the floating button is in use over another app, and to finish a transcription for a connected watch. |
| `FOREGROUND_SERVICE_DATA_SYNC` | To keep downloading an on-device model when you leave the App. |
| Accessibility service | The optional floating dictation button; see section 2.7. |

The App requests the microphone permission only for dictation and uses it only
while you are actively recording. **The App does not request access to your
contacts.**

You can teach the App a contact's name so it stops autocorrecting it, and that
works without giving it your address book: you either pick a single contact in
the system's own contact picker — which hands over that one contact and nothing
else — or select a contacts file you exported yourself. Only the name is taken
from it, never numbers, addresses or anything else, and it is stored in your
personal dictionary on the device, exactly like any other word you add there.
You can see and delete these names in the App's dictionary settings.

---

## 5. Data storage and retention

- **On your device:** API keys, settings, prompts and your dictation history
  remain on your device until you delete them in the App or uninstall it. If you
  use Android's own backup, it holds a copy of the settings (section 2.6).
  Temporary audio recordings are deleted automatically after transcription.
- **With your chosen provider:** any retention of audio or text is governed by
  that provider's policy, not by us.
- **With the Developer:** nothing.

To erase all locally stored data, clear the App's keys, history and settings in
its settings screens, or uninstall the App.

---

## 6. We do not collect what you type

Although Dictate Keyboard is an input method (a keyboard), it does **not** record,
log, store, or transmit your general typing. Only audio you deliberately record
for dictation is processed, and only for the purpose of returning a transcript.
Password fields and incognito mode are excluded from the dictation history
entirely; section 2.3 names the one request whose field the App cannot see.

---

## 7. You do not have to take our word for any of this

The App is open source, in a public repository:

**<https://github.com/DevEmperor/DictateKeyboard>** — the App under `app/` and
`lib/`.

You can read every line, including the parts this policy describes: what is sent
to a provider and when. The App is licensed under the Apache License 2.0; you
are free to build it yourself rather than install ours.

---

## 8. Data security

Data sent to AI providers is transmitted over encrypted HTTPS connections. The one exception is a plain `http://` address you enter
yourself for a server of your own; it is allowed for a server on your home
network, and the App warns under the address field that such a connection is not
encrypted. Your credentials and settings are kept in the App's private,
sandboxed storage, which on Android is not accessible to other apps. No method
of transmission or storage is 100% secure.

---

## 9. Children's privacy

The App is not directed at children under the age of 13 (or the equivalent
minimum age in your jurisdiction), and we do not knowingly process data from
children. Note that the third-party AI providers may impose their own age
requirements.

---

## 10. International data transfers

The AI providers you choose may operate servers in other countries (for example
the United States). When you send audio or text to a provider, that data may be
processed in the country where the provider operates, under that provider's
policies. SiliconFlow processes in mainland China. Scaleway and OVHcloud, and the
EU regions of Soniox and OpenRouter, keep processing in the EU (section 3.1).


---

## 11. Your choices and rights

- You decide whether to use any AI provider and which one — or none, using
  on-device recognition.
- You can change or delete your API keys at any time in the App's settings.
- You can delete your dictation history, your custom prompts and reset settings
  in the App.
- You can uninstall the App to remove all locally stored data.
- Under the GDPR you have the rights of access, rectification, erasure,
  restriction, data portability and objection (Art. 15–21), and the right to
  complain to a supervisory authority.
- For data already processed by a third-party provider, please exercise your
  rights directly with that provider, who is the controller for that data.

---

## 12. Changes to this policy

We may update this Privacy Policy from time to time. Material changes will be
reflected by updating the "Last updated" date above and publishing the new version
at this location. Continued use of the App after an update constitutes acceptance
of the revised policy.

---

## 13. Contact

If you have questions or requests regarding this Privacy Policy, contact:

**Jannis Zahn** (DevEmperor) — contact@devemperor.net
Talstraße 84, 35625 Hüttenberg, Germany

Project repository: https://github.com/DevEmperor/DictateKeyboard
