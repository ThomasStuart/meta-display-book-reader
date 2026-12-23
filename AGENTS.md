# AGENTS.md

## Project Overview
Native Kotlin Android companion app (`com.lensdefine.reader`) for **Meta Ray-Ban Display** using the **Meta Wearables DAT SDK** (`mwdat-core`, `mwdat-camera`, `mwdat-display`, `mwdat-inputs`, `mwdat-speech`, `mwdat-mockdevice`).

## Architecture & Constraints
- **Display & Input**: 600x600 right-eye HUD with Neural Band EMG gestures.
- **Locked-Phone Operation**: Use an Android Foreground Service for Pixel 11 Pro XL locked-phone operation.
- **Camera Privacy**: Use a capture-first flow (`capturePhoto()` while stream is active) and close the stream immediately after capture so the privacy LED turns off.
- **HUD UI**: Pure-black FlexBox UI sent via `display.sendContent()`. Always provide explicit **Done**, **Voice Fix**, and **Retry** buttons (there is no hardware Back button).
- **v1 Pipeline (Point-at-a-Word Book Reader)**:
  1. Capture photo from glasses.
  2. Detect pointing finger with **MediaPipe Hands**.
  3. Extract text with **ML Kit OCR**.
  4. Look up the pointed word in an **offline dictionary** and render the definition on the HUD.

## Build & Verification
- Developer Mode `manifestPlaceholders` (`metaAppId = "0"`, `metaClientToken = "0"`) are configured in `app/build.gradle.kts`.
- Run `./gradlew assembleDebug` to verify compilation.
