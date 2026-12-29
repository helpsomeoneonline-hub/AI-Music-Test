# AI Music Test

One function from AI-Music-Producer, on its own: **music for a video, played by instruments you like.**

- The app watches a video (movement, cuts, light) and works out its highs and lows. They can be redrawn by hand, or an AI can look too, with your own key.
- **New tune:** writes a tune that follows the video. **Keep my tune:** the melody stays, the instruments change.
- Instruments come out of songs you add (single notes are lifted from the split parts), or from the app's own set.
- Every instrument has a row on the one screen: change, add, mute, volume, job, remove.

Installs beside the full app as `com.byso.musictest`. Splitting uses Demucs `htdemucs_6s` (MIT, Meta) in ONNX form, downloaded once and checked by SHA-256. Instrument recordings: Fluid R3 GM by Frank Wen, CC BY 3.0.

Every push to `main` tests the app on an emulator. With the `SIGNING_BUNDLE` secret set, it also releases a signed APK.
