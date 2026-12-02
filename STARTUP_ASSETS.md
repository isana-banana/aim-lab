# Startup screens and required bundled assets

The app flow is:
1. Portrait splash screen with an animated GIF logo.
2. A one-second loading screen with a horizontal progress bar. The progress duration is controlled by `loadingDurationMs` in `MainActivity.kt`; later asset or data downloads can replace the timed demo progress.
3. Gameplay screen with looping background music and a music toggle.

Place these exact files in `app/src/main/assets/`:
- `splash_logo.gif` — supplied animated black-background logo.
- `loading_background.png` — supplied Plant vs the Universe loading illustration.
- `gameplay_background.png` — supplied garden gameplay illustration.
- `nature.mp3` — supplied background music.

The app has visual fallbacks when an asset is absent, so it can still compile while assets are being staged. Background music starts automatically on gameplay entry when `nature.mp3` is bundled. The loading duration is currently 1,000 ms for this first build.
