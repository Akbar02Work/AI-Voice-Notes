# Google Play release checklist

This is a release worksheet, not completed Play Console answers or evidence of a production launch. Verify every claim against the final signed build, live backend, provider agreements and Console configuration.

## Release configuration and listing

- [ ] Select the release scope. A release built with an empty `cloud.api.base.url` is offline-only for note processing; model downloads still use the network. Do not list purchases or cloud processing as available for that build.
- [ ] For a cloud build, set a production HTTPS URL and verify the backend, purchases, provider contracts and every cloud scenario below. Cloud selection requires explicit consent; buying or restoring a subscription must not silently upload old recordings. Check mode and access again before queued uploads.
- [ ] Verify `com.akbar02work.voicenotes`, version code, upload key, Play App Signing, supported arm64 devices, target API, and a fresh signed AAB. CI produces unsigned release builds and does not prove signing or store readiness.
- [ ] Replace outdated store screenshots and descriptions with the actual RU/EN build. Verify the advertised features, pricing, supported devices, contact details, content rating, ads and target audience in Play Console. Do not claim unmeasured recognition quality or unavailable tiers.
- [x] On 2026-12-27 all four public documents returned HTTP 200 without sign-in and contained the complete bundled text after whitespace normalization. English [privacy policy](https://www.akbar02work.com/legal/voicenotes/privacy.html) and [terms](https://www.akbar02work.com/legal/voicenotes/terms.html), Russian [privacy policy](https://www.akbar02work.com/legal/voicenotes/privacy-ru.html) and [terms](https://www.akbar02work.com/legal/voicenotes/terms-ru.html).
- [ ] Recheck the public and bundled documents against the final release and backend configuration before rollout.

## Data safety and deletion

Use [Google Play's Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en) to complete the form for the exact build, all SDKs, network traffic and service-provider agreements. The following are review points, not final declarations:

- On-device recordings, note text and downloaded models remain on the device in local mode. Model downloads contact external infrastructure and may expose ordinary network metadata; investigate SDK and provider behavior before answering the form.
- In a cloud-enabled build, audio, transcript, summary and subscription-related data are sent or processed off device. Consider **Audio → Voice or sound recordings**, **App activity → Other user-generated content**, and **Financial info → Purchase history**, plus any applicable identifiers and diagnostics. Verify all collection, sharing, purposes, optionality and encryption from actual traffic and agreements. Do not assume third-party transfers are exempt from sharing declarations.
- Audio is written to a temporary server file, so do not mark it as ephemeral processing solely because the file is deleted after processing. Completed result text becomes unavailable for replay after 24 hours; scheduled live-database cleanup runs periodically and may be delayed by outages. Crash-left audio, backups and provider copies require separate retention and deletion procedures. Do not promise immediate deletion or no provider training without evidence.
- The intended Android backup rules exclude the notes database, recordings, downloaded models and app preferences from cloud backup and device transfer. Verify both legacy and Android 12+ rules in the final build and test restore. Local trash is not automatically emptied on a fixed schedule. Provide a working support and deletion channel, including a verified way to identify and delete cloud subscription data; local deletion does not retract data already sent to a provider.
- Cloud-enabled feedback submits only a reason (`inaccurate`, `offensive` or `other`), without note text or audio; verify transport and server handling. The offline-only variant opens an email draft containing the reason, without a recording or text. Verify the support mailbox and the fallback if no email client is installed. Review the [AI-generated content policy](https://support.google.com/googleplay/android-developer/answer/13985936?hl=en) and confirm the applicable reporting requirements for each build.

## Subscriptions and cloud operations

The intended Standard product is `cloud_ai_subscription`, with `standard-monthly` and `standard-yearly` base plans. The configured Standard allowance is 400 minutes per month and up to 30 minutes per recording; the trial limit is 45 minutes for the whole trial. Verify exact prices, trial length and eligibility, renewal, cancellation, limits and disclosures against Play Console and the backend. Do not enable a trial until its terms are clearly disclosed and tested. Hide or remove offers unavailable in this build.

- [ ] Apply database migrations and verify production settings, HTTPS, secure secrets, real Play verification, provider routing and RTDN delivery. Prevent webhook query tokens and request bodies from entering access logs at every hop. Monitor failures, cleanup and acknowledgement deadlines; verify backup restore and deletion.
- [ ] On a signed test-track build, exercise purchase, pending-to-paid, acknowledgement, restore, cancellation, renewal, grace, hold, refund and revoke, including loss of network and duplicate or delayed notifications. Confirm quota is reset only for an eligible paid period, including trial-to-paid and annual windows. Verify recovery after a failed acknowledgement without relying solely on app restarts.
- [ ] Verify processing retries, expired-result handling and explicit confirmation before a new paid operation. Confirm failures preserve the recording and that untrusted summaries are not presented as reliable results.
- [ ] Record provider retention, training, subprocessors, terms and allowed fallback routes. Test real short and maximum-size recordings, failure/recovery, RU/EN quality, latency and cost; obtain the required agreements before publishing claims.

## Permissions, quality and rollout

- [ ] Verify microphone recording stops or saves safely on navigation, backgrounding and interruption. Review the notification permission and behavior when it is denied.
- [ ] The manifest declares `dataSync` and `mediaProcessing` foreground service types for WorkManager. Confirm each actual use and timeout behavior against [Android's service-type guidance](https://developer.android.com/develop/background-work/services/fgs/service-types), and prepare applicable Play Console descriptions and videos.
- [ ] Test a clean install, recording without a model, standalone Fast ASR download, interrupted downloads, offline playback and processing, restore/export, large fonts, RU/EN and representative real devices. Review the Play pre-launch report and accessibility.
- [ ] Use internal testing first; provide working reviewer access and instructions for restricted functionality. For personal developer accounts created after 13 November 2023, [Google requires at least 12 opted-in closed testers for 14 continuous days](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en) before applying for production access. Confirm the account's actual requirements and production approval before rollout.
