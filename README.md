# 📖🕶️ LensDefine — AR Book Reader for Meta Ray-Ban Display

**Point at any word in a real paper book, pinch your fingers, and see the definition float right inside your glasses.**

No pulling out your phone. No typing. Your phone stays locked in your pocket while you stay immersed in your book.

---

## ✨ What You See Inside the Glasses

| 👀 Real Through-the-Lens View (Meta Ray-Ban Display) | 🎬 Full 4-Step HUD Walkthrough |
| :---: | :---: |
| <img src="docs/media/through-the-lens-photo.jpg" width="320" alt="Real photo looking through the right lens of Meta Ray-Ban Display glasses showing LensDefine floating over a physical book" /> | <img src="docs/media/hud-walkthrough.gif" width="380" alt="Slowed-down animated walkthrough of the 600x600 right-eye HUD defining dilapidated inside Meta Ray-Ban Display glasses" /> |
| Actual photo looking through the right lens over *Morning Star* — pure black renders completely transparent! | Pinch to capture → AI defines **`dilapidated`** → pinch **Done** or swipe right to **Retry**. |

<details>
<summary><b>🎥 Watch the slowed-down through-the-lens clip (Click to expand)</b></summary>

<p align="center">
  <br />
  <img src="docs/media/through-the-lens-demo.gif" width="340" alt="Slowed-down through-the-lens clip of LensDefine floating inside Meta Ray-Ban Display glasses" />
</p>

</details>

| 1️⃣ Ready to Read | 2️⃣ Pinch to Snap | 3️⃣ Finding Your Word | 4️⃣ Instant Definition |
| :---: | :---: | :---: | :---: |
| <img src="docs/media/hud-1-ready.png" width="210" alt="Step 1 Ready HUD" /> | <img src="docs/media/hud-2-capturing.png" width="210" alt="Step 2 Capturing HUD" /> | <img src="docs/media/hud-3-defining.png" width="210" alt="Step 3 Defining HUD" /> | <img src="docs/media/hud-4-definition.png" width="210" alt="Step 4 Definition HUD for dilapidated" /> |
| Point under any word in your book. | Pinch index + thumb on the **Neural Band** to snap a quick photo. | AI finds your fingernail & reads the word in context. | Pinch **Done** to keep reading, or swipe right to **Retry**. |

---

## 🪄 How It Works (In ~3 Seconds)

1. **👉 Point under a word** on any physical book page.
2. **🤏 Pinch your fingers** — the **Meta Neural Band** wristband detects the gesture and tells your glasses to snap a single photo (turning the camera and privacy LED right back off to save battery).
3. **🧠 AI reads what you're pointing at** — your companion Android app finds your exact fingernail, reads the word directly above it using the surrounding sentence for context, and writes a short 1–2 line definition.
4. **📖 Definition floats in your right lens** — glance at the meaning, pinch **Done**, and never lose your place on the page.

---

## 📸 Real-World Success Stories (Behind the Scenes on the Phone)

While the glasses show only the clean floating definition, the companion app on your phone logs **what the glasses camera saw (Section 6)** and a **Super-Zoom (Section 7)** showing the 🔴 red dot on your fingernail and the 🟢 green highlight box around the word it read.

### Example 1 — `"dilapidated"` *(1.9s via Gemini 3.5 Flash)*

| 🕶️ Live Glasses HUD Mirror (Section 5) | 📷 Glasses POV & 🔍 Super-Zoom (Sections 6 & 7) |
| :---: | :---: |
| <img src="docs/media/success-1-dilapidated-hud.jpg" width="320" alt="Phone companion HUD preview showing dilapidated definition" /> | <img src="docs/media/success-1-dilapidated-debug.jpg" width="320" alt="Glasses camera POV photo and super-zoom highlighting dilapidated above fingernail" /> |
| Definition pushed directly to the right-eye lens: **dilapidated (adjective)** — *"In a state of disrepair or ruin as a result of age or neglect."* | Glasses snapped a 1st-person book photo (`1080×1440`), closed the stream, locked onto the fingernail (🔴), and boxed **`dilapidated`** (🟢). |

### Example 2 — `"meek"` *(2.5s via Gemini 3.5 Flash)*

| 🕶️ Live Glasses HUD Mirror (Section 5) | 📷 Glasses POV & 🔍 Super-Zoom (Sections 6 & 7) |
| :---: | :---: |
| <img src="docs/media/success-2-meek-hud.jpg" width="320" alt="Phone companion HUD preview showing meek definition" /> | <img src="docs/media/success-2-meek-debug.jpg" width="320" alt="Glasses camera POV photo and super-zoom highlighting meek directly above fingernail" /> |
| Definition pushed directly to the right-eye lens: **meek (adjective)** — *"Quiet, gentle, and easily imposed on; submissive or modest."* | Pixel-tight green box locked right onto **`meek`** directly above the red fingernail dot. |

---

## 💰 Real-World Cost to Run

Based on real telemetry from **31 live book-page lookups** on `gemini-3.5-flash` (routing to Gemini 3.6 Flash, ~1,309 input tokens + ~108 output tokens per lookup at \$1.50/1M input & \$9.00/1M output):

| Reading Scope | Estimated Lookups | Estimated API Cost |
| :--- | :---: | :---: |
| **1 Word Lookup** | 1 | **~\$0.003** (~0.3¢) |
| **1 Chapter** *(typical reading)* | 5–8 | **~\$0.02** |
| **1 Full Novel** *(~30 chapters)* | 150–200 | **~\$0.45 – \$0.60** |
| **\$5.00 AI Studio Credit** | **~1,700 words** | **~8–11 full novels** |

*(Want it even cheaper? Swap `GEMINI_MODEL=gemini-3.5-flash-lite` in `local.properties` — or disconnect Wi-Fi to fall back to the free bundled 102k-word offline dictionary.)*

---

## 🛠️ What Powers It

- **🕶️ Glasses & Wristband:** Meta Ray-Ban Display (600×600 right-eye color HUD + 12 MP camera) + Meta Neural Band (EMG finger-pinch & swipe gestures).
- **📱 Phone Companion:** Native Kotlin + Jetpack Compose Android app running a locked-phone **Foreground Service** on a Pixel 11 Pro XL.
- **🧠 Vision & Definitions:** **Gemini 3.5 Flash** (locates the pointing finger + reads the target word in sentence context) paired with **Google ML Kit OCR** (pixel-tight word box snapping) and a **102,000-word offline SQLite dictionary** fallback.
- **🔋 Privacy & Battery First:** Uses a capture-first camera flow — opens the camera stream only for the split second needed to snap one frame, then closes it immediately so the privacy LED turns off.

<details>
<summary><b>⚙️ Developer Setup & Build Instructions (Click to expand)</b></summary>

<br />

1. **Prerequisites:**
   - Android Studio (`minSdk = 34`, Android 14+).
   - Meta Ray-Ban Display glasses paired to the **Meta AI** app with **Developer Mode** enabled (or test without hardware using the built-in `MockDeviceKit` toggle!).
   - A Gemini API key from [Google AI Studio](https://aistudio.google.com/apikey).

2. **Configure `local.properties` (gitignored):**
   ```properties
   sdk.dir=/Users/<you>/Library/Android/sdk
   GEMINI_API_KEY=your_api_key_here
   # Optional: override model (defaults to gemini-3.5-flash)
   # GEMINI_MODEL=gemini-3.5-flash
   ```

3. **Build & Install:**
   ```bash
   ./gradlew installDebug
   ```

4. **First Run on Phone:**
   - Grant Bluetooth & Notification permissions + Battery Optimization exemption (**Section 1**).
   - Tap **Start Service** (**Section 2**).
   - Tap **Register** + **Grant Glasses Camera** (**Section 3** — one-time handshake with Meta AI).
   - Tap **Connect HUD** (**Section 5**), lock your phone, open a book, and start reading!

</details>
