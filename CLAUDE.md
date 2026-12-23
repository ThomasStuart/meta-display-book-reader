# CLAUDE.md

## Project Overview
Native Kotlin Android companion app (`com.lensdefine.reader`) for **Meta Ray-Ban Display** using the **Meta Wearables DAT SDK** (`mwdat-core`, `mwdat-camera`, `mwdat-display`, `mwdat-inputs`, `mwdat-speech`, `mwdat-mockdevice`).

## Architecture
- **Target Hardware**: Meta Ray-Ban Display (600x600 right-eye HUD) + Neural Band EMG gestures, paired with a Pixel 11 Pro XL.
- **Background Execution**: Runs via an Android **Foreground Service** so the app continues operating reliably when the phone is locked.
- **Camera Flow (Capture-First)**:
  - Call `capturePhoto()` while the camera stream is active.
  - Close the camera stream immediately after capture to turn off the privacy LED.
- **Display UI**:
  - Pure-black (`#000000`) FlexBox UI sent via `display.sendContent()`.
  - Explicit **Done**, **Voice Fix**, and **Retry** buttons (no hardware Back button on the glasses).
- **v1 Feature — Point-at-a-Word Book Reader**:
  - **MediaPipe Hands** for fingertip/pointing detection.
  - **ML Kit OCR** for text recognition around the pointed word.
  - **Offline Dictionary** for instant word lookup and definition rendering on the 600x600 HUD.

## Build & Verification
- Developer Mode uses `manifestPlaceholders["metaAppId"] = "0"` and `manifestPlaceholders["metaClientToken"] = "0"` in `app/build.gradle.kts`.
- Build with `./gradlew assembleDebug`.
