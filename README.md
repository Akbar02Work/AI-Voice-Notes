# AI Voice Notes

[![Android CI](https://github.com/Akbar02Work/AI-Voice-Notes/actions/workflows/android.yml/badge.svg)](https://github.com/Akbar02Work/AI-Voice-Notes/actions/workflows/android.yml)

AI Voice Notes is an Android app for recording, playing, transcribing and summarizing voice notes. It supports Russian and English on-device speech models, local summaries, a notes list and trash. Models are downloaded over the network; recordings and notes stay on the device when local processing is selected.

The release build is offline-only for note processing when `cloud.api.base.url` is unset or blank. It can still use the network for model downloads. Fast speech recognition can be installed independently of the local summary model. A recording can also be saved without a model.

Cloud Premium is implemented but is not yet production-verified. A cloud-enabled build needs a configured HTTPS backend, a verified Google Play subscription and the user's explicit selection of cloud processing. Queued work rechecks cloud access before sending. Buying or restoring a subscription does not itself constitute consent to upload a recording. The cloud service sends recordings and text to configured AI providers and uses a quota; see the [release checklist](docs/play-release.md) before enabling it.

Notes and recordings are excluded from Android backup and device transfer. Uninstalling the app or changing devices can remove them; export important content first. Trash is local and is not automatically emptied on a fixed schedule.

The app targets Android 7.0 and later on arm64 devices. The repository includes the [product film source](media/promo-2026-10-v3/README.md). Build and release verification requirements are in the [Google Play checklist](docs/play-release.md).

## Features

- **Recording.** Audio is saved before processing starts, also without an installed model. An interrupted or failed note keeps its recording and can be retried.
- **On-device speech recognition.** Russian and English, each with a fast Zipformer model and a recommended one: GigaAM-v3 for Russian, Parakeet for English.
- **On-device summaries.** A Qwen2.5 model writes the title and the summary; without it the app extracts them from the transcript.
- **Cloud AI Premium.** A Google Play subscription with 400 minutes a month and notes up to 30 minutes. Audio is uploaded only after explicit consent, and a failed request may qualify for a quota refund once the server confirms it.
- **Model downloads.** Resumable, checked against SHA-256, and a new model replaces the old one only after verification.
- **Library.** Search across titles and transcripts, pin, rename, multi-select, share, copy, export to `.txt`, and a trash with restore.
- **Appearance.** Light, dark and black themes, system colors, a palette or a custom HEX accent, adjustable card previews, English and Russian interface.

## Product film

[![AI Voice Notes — watch the 28-second film](screenshots/film.png)](https://www.akbar02work.com/projects/voicenotes/promo-v3-1080p.mp4)

[Watch the film in 1080p](https://www.akbar02work.com/projects/voicenotes/promo-v3-1080p.mp4) · 28 seconds

## Screenshots

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="screenshots/notes-list-dark.jpg">
    <img src="screenshots/notes-list-light.jpg" alt="Notes by date" width="30%">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="screenshots/recording-dark.jpg">
    <img src="screenshots/recording-light.jpg" alt="Recording a thought" width="30%">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="screenshots/processing-dark.jpg">
    <img src="screenshots/processing-light.jpg" alt="Transcribing audio" width="30%">
  </picture>
</p>

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="screenshots/summary-dark.jpg">
    <img src="screenshots/summary-light.jpg" alt="Writing a summary" width="30%">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="screenshots/note-details-dark.jpg">
    <img src="screenshots/note-details-light.jpg" alt="Playback and transcript" width="30%">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="screenshots/offline-models-dark.jpg">
    <img src="screenshots/offline-models-light.jpg" alt="On-device models" width="30%">
  </picture>
</p>

[Model selection and appearance settings](screenshots/README.md)

## Build and verification

Use JDK 17 and Android SDK 36. Set `sdk.dir` in your local `local.properties` if needed.

```sh
./gradlew testDebugUnitTest assembleDebug
./gradlew assembleRelease bundleRelease lintRelease
```

The Play build uses `com.akbar02work.voicenotes`. Android installs it separately from the [earlier demo APK](https://github.com/Akbar02Work/AI-Voice-Notes/releases/tag/v1.0.1) with package ID `com.example.voicenotes`. Export important notes from the old installation before removing it. Its private recordings do not transfer automatically.

For a cloud build, set `cloud.api.base.url` to the backend HTTPS URL. A Gradle property takes precedence over `local.properties`. Release builds are unsigned unless you configure [local signing](keystore.properties.example). Keep signing credentials outside Git.

[Privacy policy](https://www.akbar02work.com/legal/voicenotes/privacy.html) · [Terms of use](https://www.akbar02work.com/legal/voicenotes/terms.html) · [Project case study](https://www.akbar02work.com/projects/voicenotes)
