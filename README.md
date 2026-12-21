# Chitra

A free, ad-free Android video player: libmpv engine, Jetpack Compose UI, folder-first library.

## Build

Requires the Android SDK (compileSdk 37) and a JDK 17+ (Android Studio's bundled JBR works).

```bash
./gradlew :app:assemblePlayDebug   # Google Play variant
./gradlew :app:assembleFullDebug   # adds All files access (GitHub / F-Droid / sideload)
```

Outputs one APK per ABI in `app/build/outputs/apk/<variant>/debug/`. Ship an App Bundle to Play.

### Variants

| | `play` | `full` |
|---|---|---|
| Library | MediaStore | MediaStore |
| Subtitles next to a video | from folders linked in **Storage access** (SAF) | automatic for every video (opened by path) |
| `MANAGE_EXTERNAL_STORAGE` | no | yes |
| Google Play | ✅ | ❌ likely rejected: Play only allows *All files access* for apps whose core purpose is file management |

## Modules

| Module | What it owns |
|---|---|
| `core/player` | `PlayerEngine` interface, `MpvPlayerEngine` (libmpv), `VideoSurface`, `MpvThumbnailer`. Only module that touches libmpv. |
| `core/media` | MediaStore scan grouped by folder, thumbnail cache, Room DB for resume positions. |
| `core/designsystem` | Theme, colours, type, small components (`GlassPill`, `ChitraIconButton`, …). |
| `app` | Library + folder screens, `PlayerActivity` (immersive, PiP, auto-rotate), gestures, controls, settings sheet. |

## Engine decisions

- **libmpv** via `dev.jdtech.mpv:libmpv` (prebuilt FFmpeg + mpv 0.42, 4 ABIs). **License: GPL-3.0**, so the app must be open source. Swap in an LGPL build later; only `core/player` changes.
- `hwdec=mediacodec,mediacodec-copy`, then software. Emulators are forced to software (their MediaCodec stalls mpv).
- `vo=gpu` + `profile=fast`, `SurfaceView` (hardware overlay), `Surface.setFrameRate()` matches the display refresh rate to the video.
- **Threading:** every mpv call runs on one dedicated thread; the UI thread never waits on mpv. Position comes from a 1 Hz `time-pos` notification plus a local clock, so reading it costs nothing.

## Gestures (`PlayerGestures.kt`)

The first 300 ms decide what a touch is:
- **Tap:** centre toggles the controls; double tap on the left/right third skips ±10 s, and more taps keep adding.
- **Horizontal swipe:** scrub. A full-width swipe covers up to 3 minutes, with keyframe previews while dragging and an exact seek on release.
- **Hold:** 2×. Slide left/right while holding to step through 0.5 / 1 / 1.5 / 2 / 2.5 / 3 / 4×, with a haptic tick per step. Speed returns to normal on release.
- **Vertical swipe:** left half = brightness (this window only), right half = volume.
- **Pinch:** Fill ↔ Fit.

## Library

- **View** (sliders button, top right): Cards, Grid, Compact or List, plus **Show previews**. Off replaces every video frame (folders, Continue watching, video rows, vault) with a plain icon.
- **Long-press a video:** Play, or Move to vault.

## Vault

- **Open it:** long-press the "Library" title. Unlocks with the device's fingerprint, face or screen lock (Android 10+ biometric prompt; the confirm-credential screen on older versions). Needs a screen lock to be set.
- **Moving a video in:** it's copied to app-private storage (`filesDir/vault`), then Android's own dialog asks to delete the original. Declining keeps the video in the library and discards the copy.
- **Vault videos** are invisible to MediaStore, the gallery and other apps. Screenshots, screen recording and the recents preview are blocked while the vault or a vault video is open. The vault locks whenever the app leaves the screen.
- **Not encrypted** beyond Android's own storage encryption; a rooted device could read the files.
- **Uninstalling Chitra deletes the vault.** "Restore to gallery" moves a video back to `Movies/Chitra`.

## Player

- **Volume keys** change the media volume without the system panel and show Chitra's own HUD.
- **HW / SW badge** (top bar) switches between hardware (MediaCodec, zero-copy) and software (FFmpeg) decoding live.
- **Orientation** button cycles: Auto (match the video), Landscape, Portrait, Rotate with phone. Remembered.
- **Background play** (headphones button): leaving the app keeps the audio playing with the video track switched off, plus a media notification, lock-screen and headset controls. With it on, Home goes to background audio instead of picture-in-picture.
- Pauses for calls and other apps' audio (audio focus) and when headphones are unplugged.

## File operations

- In a folder, **long-press** a video to start selecting; tap to add more; **Select all**.
- **Delete** moves the selection to the system trash (Android 11+, restorable for 30 days) behind one system confirmation; older Android deletes.
- **Move to vault** works on the whole selection.

## Thumbnails

MediaStore's thumbnail when it has one; otherwise mpv decodes a frame itself (offscreen GPU render, read back, saved as JPEG). That covers WMV, MPEG-2, HEVC 10-bit, AVI… anything the player plays. Verified on a Galaxy S25 Ultra.

## Known gaps / next steps

1. The mpv thumbnail fallback renders black on the Android **emulator** (its GPU), so the emulator shows placeholders. Real devices are fine.
2. Videos in folders with a `.nomedia` file aren't listed (MediaStore skips them). Linked folders could be scanned for them.
3. Some MKVs have no duration in MediaStore (shows 0:00). Fill it from mpv during the thumbnail pass and store it in Room.
4. On-device AI subtitles (sherpa-onnx + Whisper/Moonshine): not started. The hook is marked in `PlayerSheet.kt`.
5. Not yet built: lock mode, A-B loop, sleep timer, equaliser, sort/filter in folders, settings screen, network streams UI.

## License

Chitra is free software, licensed under the [GNU General Public License v3.0](LICENSE).
It links libmpv and FFmpeg (via `dev.jdtech.mpv:libmpv`), which are GPL-3.0 in this build.
