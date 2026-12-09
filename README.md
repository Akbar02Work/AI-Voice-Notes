# AI Voice Notes

[![Android CI](https://github.com/Akbar02Work/AI-Voice-Notes/actions/workflows/android.yml/badge.svg)](https://github.com/Akbar02Work/AI-Voice-Notes/actions/workflows/android.yml)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Android](https://img.shields.io/badge/Android-7%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

AI Voice Notes is a native Android app that turns short recordings into searchable notes with a transcription, title, summary, and playable audio. Processing runs fully on device (Russian and English speech-to-text plus a local summary model), with an optional Cloud Premium mode in development.

The project focuses on a polished recording flow, recoverable failure states, and offline inference that does not treat arbitrary model files as interchangeable.

## Product film

Say it messy. AI cleans it up.

https://github.com/user-attachments/assets/a18a67f3-7fea-4fe2-8bac-fbb46ade8d16

## Download

The latest [AI Voice Notes release](https://github.com/Akbar02Work/AI-Voice-Notes/releases/latest)
includes a debug-signed APK for arm64 Android devices, intended for portfolio evaluation.

## Screenshots

<table>
<tr>
<th>Notes list</th>
<th>Processing</th>
<th>Note details and playback</th>
</tr>
<tr>
<td>
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="screenshots/notes-list-dark.jpg">
  <img src="screenshots/notes-list-light.jpg" alt="Completed English notes with generated titles and summaries" width="260">
</picture>
</td>
<td>
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="screenshots/processing-dark.jpg">
  <img src="screenshots/processing-light.jpg" alt="A new recording being processed alongside saved notes" width="260">
</picture>
</td>
<td>
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="screenshots/note-details-dark.jpg">
  <img src="screenshots/note-details-light.jpg" alt="Audio playback, English summary, and full transcription" width="260">
</picture>
</td>
</tr>
</table>

<table>
<tr>
<th>Cloud model selection</th>
<th>Offline models</th>
<th>Appearance and language</th>
</tr>
<tr>
<td>
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="screenshots/models-dark.jpg">
  <img src="screenshots/models-light.jpg" alt="Transcription model selection from the active provider catalog" width="260">
</picture>
</td>
<td>
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="screenshots/offline-models-dark.jpg">
  <img src="screenshots/offline-models-light.jpg" alt="Installed and active on-device Russian speech model" width="260">
</picture>
</td>
<td>
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="screenshots/settings-dark.jpg">
  <img src="screenshots/settings-light.jpg" alt="Theme, dynamic color, and language settings" width="260">
</picture>
</td>
</tr>
</table>

## Highlights

- One-tap AAC recording with clear recording, processing, draft, failure, and retry states
- AI transcription plus generated titles and summaries
- Four downloadable offline profiles for Russian and English, with Fast and Recommended options powered by sherpa-onnx
- On-device Qwen2.5 GGUF summaries with an extractive fallback
- Resumable model downloads with size checks, SHA-256 verification, and atomic activation
- Local Room storage with pinned notes, a recoverable trash, and playable original audio
- English and Russian localization
- Material 3 appearance settings adapted from Lumingo, including system, light, dark, AMOLED, and custom colors

## Processing modes

| Mode | Transcription | Title and summary | Network |
| --- | --- | --- | --- |
| On device (free) | sherpa-onnx, with Fast and Recommended profiles for Russian and English | Qwen2.5 GGUF with an extractive fallback | Model download only |
| Cloud Premium (in development) | Server-selected speech-to-text | Server-selected AI model | Required |

Cloud Premium uses a separate backend that verifies Google Play purchases, tracks minute quotas, and calls AI providers with server-managed credentials. The Android client supports debug testing of cloud processing. Google Play Billing and the purchase UI are planned for a later phase.

Built by [Akbar Azizov](https://www.akbar02work.com) as a portfolio-focused Android project.

[Read the AI Voice Notes case study →](https://www.akbar02work.com/projects/voicenotes)

The product film's [Remotion source and render instructions](media/promo-2026-10-v3/README.md)
are included in this repository. Generated exports and dependencies are excluded.
