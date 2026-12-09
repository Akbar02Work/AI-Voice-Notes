# Google Play release checklist

Reference answers for Play Console. Keep them in sync with the app and the
[privacy policy](https://www.akbar02work.com/legal/voicenotes/privacy.html).

## App identity

| Field | Value |
| --- | --- |
| Package name | `com.akbar02work.voicenotes` |
| Privacy policy URL | https://www.akbar02work.com/legal/voicenotes/privacy.html |
| Terms of use URL | https://www.akbar02work.com/legal/voicenotes/terms.html |
| Contact email | Akbar02work@gmail.com |
| Ads | No |
| Target audience | 13+ (not designed for children) |

## Subscription products

| Item | ID |
| --- | --- |
| Subscription | `cloud_ai_subscription` |
| Base plan, monthly, auto-renewing | `standard-monthly` |
| Base plan, yearly, auto-renewing | `standard-yearly` |
| Free trial (optional) | Offer on either base plan, free phase such as `P7D`, eligibility "new customer acquisition" |

The app shows plans from Play, yearly first. The backend maps both base plans to the
Standard tier (400 min/month, notes up to 30 min).

## Data safety

**Does your app collect or share any of the required user data types?** Yes.

**Is all of the user data collected by your app encrypted in transit?** Yes (HTTPS only).

**Do you provide a way for users to request that their data is deleted?** Yes: by email,
as described in the privacy policy. On-device data is deleted in the app or by uninstalling.

Data processed only on the device (on-device mode) is not "collected" in Google's sense
and is not declared. Data sent to AI providers on our behalf counts as processing by
service providers, not "sharing".

| Data type | Collected | Shared | Ephemeral | Required or optional | Purpose |
| --- | --- | --- | --- | --- | --- |
| Audio → Voice or sound recordings | Yes | No | Yes (deleted right after processing) | Optional (Cloud AI only) | App functionality |
| Personal info → Other user-generated content (transcripts, titles, summaries) | Yes | No | No (kept up to 24 h) | Optional (Cloud AI only) | App functionality |
| Financial info → Purchase history (subscription status) | Yes | No | No | Optional (Cloud AI only) | App functionality, Account management |

Not collected: location, contacts, identifiers, app activity, web history, crash logs,
diagnostics, device IDs. There is no analytics or advertising SDK.

## Permissions and declarations

- `RECORD_AUDIO`: core feature, no extra declaration.
- `POST_NOTIFICATIONS`: progress of downloads and processing.
- **Foreground service types** `dataSync` and `mediaProcessing` (WorkManager for model
  downloads and note processing): Play Console asks for a description of each use and a
  short video showing it. Prepare a screen recording of a model download and of a note
  being processed with the app in the background.

## Before the first production release

- Personal developer accounts: closed test with at least 12 testers for 14 days.
- Upload a signed AAB (`./gradlew :app:bundleRelease` with `keystore.properties`).
- Backend deployed with `GOOGLE_PLAY_USE_FAKE_VERIFIER=false`, a Google Play service
  account with access to the app, and RTDN (Pub/Sub) pointing at
  `/v1/webhooks/google-play-rtdn?token=...`.
- AI providers on paid API tiers whose terms do not allow training on API data; the
  privacy policy states that content is not used for training.
- `cloud.api.base.url` set for the release build.
