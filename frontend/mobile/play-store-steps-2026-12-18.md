# Play Store upload: steps and blockers (2026-12-18)

Where this differs from `play-store-submission-guide.md`, this file is newer.

**Do not build, sign in to Play Console or use signing keys on the Windows PC.** It has an active
backdoor (found 2026-12-18). Use the Mac or another clean device. Review also needs a secure,
always-on backend, because Google tests the live app.

## Fix first
- [ ] **Expo upgrade:** SDK 51 targets API 34; new apps must target API 36. Use SDK 54 or later. The old versionCode 2 `.aab` should be rejected.
- [ ] **Account deletion:** the web "Delete my account" button (`safar-web/app/dashboard/account/page.tsx:743`) has no action; no delete option was found in the app or backend. Play requires deletion in the app and through a web link.
- [ ] **Reviewer login:** `6000012345` / `123456` relies on OTP dev-mode, now off by default. Do not turn it back on (it opens every account). Add a fixed code for that one test account.
- [ ] **Permissions:** remove `RECORD_AUDIO` if unused. Location is now used for partner jobs, so update the data safety and content rating answers.
- [ ] **Listing text:** remove flights (switched off on the website); check insurance and loans.

## Account type
- **Organisation (recommended if the company is registered):** needs a D-U-N-S number, which can take weeks. Reported to be exempt from the tester rule; confirm with Google.
- **Personal (created after 13 Nov 2023):** closed test with at least 12 testers for 14 days in a row (not 20).

## Upload
1. Sign up at play.google.com/console, pay the one-time $25 fee, verify identity.
2. On the clean machine, change the Expo password, then from `frontend/mobile`:
   ```
   npm ci
   npx eas-cli login
   npx eas-cli build --platform android --profile production
   ```
3. Download the `.aab` from the link it gives.
4. Play Console > Create app: BhramanKaro, App, Free.
5. App content: privacy policy (https://bhramankaro.com/privacy), reviewer login, ads, content rating, 18+ audience, data safety, financial features, deletion link.
6. Store listing: icon (`store-assets/icon-512.png`) and banner (`assets/play-feature-graphic.png`) are ready; 2-8 phone screenshots still needed.
7. Testing > Internal testing: upload the `.aab`, accept Play App Signing, test login, booking and payment on a real phone.
8. Personal account only: run the closed test, then Apply for production access.
9. Production > Create release: add the build and release notes, send for review. Allow a week or more.

## Sources
- Target API: https://support.google.com/googleplay/android-developer/answer/11926878?hl=en
- Tester rule: https://support.google.com/googleplay/android-developer/answer/14151465?hl=en
- Expo SDK 54: https://expo.dev/changelog/sdk-54
