# 📖🕶️ LensDefine — AR Book Reader for Meta Ray-Ban Display

**Point at any word in a real paper book, pinch your fingers, and see the definition float right inside your glasses.**

No pulling out your phone. No typing. Your phone stays locked in your pocket while you stay immersed in your book.

---

## ✨ What You See Inside the Glasses

<p align="center">
  <img src="docs/media/hud-walkthrough.gif" width="420" alt="Animated walkthrough of the 600x600 right-eye HUD inside Meta Ray-Ban Display glasses" />
</p>

*(Pure black `#000000` renders completely transparent on the glasses lens — only the crisp white text and buttons float over your book.)*

| 1️⃣ Ready to Read | 2️⃣ Pinch to Snap | 3️⃣ Finding Your Word | 4️⃣ Instant Definition |
| :---: | :---: | :---: | :---: |
| <img src="docs/media/hud-1-ready.png" width="210" alt="Step 1 Ready HUD" /> | <img src="docs/media/hud-2-capturing.png" width="210" alt="Step 2 Capturing HUD" /> | <img src="docs/media/hud-3-defining.png" width="210" alt="Step 3 Defining HUD" /> | <img src="docs/media/hud-4-definition.png" width="210" alt="Step 4 Definition HUD" /> |
| Point under any word in your book. | Pinch index + thumb on the **Neural Band** to snap a quick photo. | AI finds your fingernail & reads the word in context. | Pinch **Done** to keep reading, or swipe right to **Retry**. |

---

## 🪄 How It Works (In ~3 Seconds)

1. **👉 Point at a word** on any physical book page.
2. **🤏 Pinch your fingers** — the **Meta Neural Band** wristband detects the gesture and tells your glasses to snap a single photo (turning the camera and privacy LED right back off to save battery).
3. **🧠 AI reads what you're pointing at** — your companion Android app finds your exact fingernail, reads the word above it using the surrounding sentence for context, and writes a short 1–2 line definition that fits that exact sentence.
4. **📖 Definition floats in your right lens** — glance at the meaning, pinch **Done**, and never lose your place on the page.

---

## 📸 Real-World Example: What the Glasses & AI Actually See

Our phone companion app includes a live debug view (**Sections 6 & 7**) showing the raw 1st-person photo from the glasses next to a **Super-Zoom** of where the AI found your finger:

| 📷 Section 6 — Raw Glasses Camera View | 🔍 Section 7 — AI Super-Zoom & Word Lock |
| :---: | :---: |
| <img src="docs/media/example-1-pov.jpg" width="380" alt="First-person photo captured by Meta Ray-Ban Display glasses while pointing at a book" /> | <img src="docs/media/example-1-zoom.jpg" width="380" alt="Super-zoomed view with red dot on fingernail and green box on the word Seizing" /> |
| **1st-person photo** snapped from the glasses while reading *Morning Star*. | 🔴 **Red dot** = detected fingernail tip • 🟢 **Green box** = **`"Seizing"`** (*"Taking control or possession of something eagerly or forcibly."*). |

*(More live reading screenshots coming below!)*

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
