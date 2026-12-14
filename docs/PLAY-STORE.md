# Publishing on Google Play: first-time checklist

This is the whole path from "no developer account" to "live on Google Play", in order. Steps marked **(you)** need your identity, payment or Google account, so only you can do them. Everything the app itself needs is already done and listed at the end.

Plan on **3 to 4 weeks** in total: a few days for identity checks, at least 14 days of closed testing (required for new personal accounts), then a few days for review.

---

## 1. Create the developer account (you)

1. Go to <https://play.google.com/console/signup> and sign in with the Google account that will own the app. It can be your normal account or a new one just for publishing.
2. Choose **Yourself** (a personal account). An organization account needs a D-U-N-S business number and isn't worth it for a free app.
3. Pay the **one-time $25 registration fee**. There is no yearly fee.
4. Fill in your legal name and address exactly as they appear on your ID. Google keeps these private for a personal account with a free app that has no in-app purchases.
5. Choose the **developer name** shown on the store under the app's title: **`D.Orlo's Apps`**. Play Console accepts capitals, spaces, periods and apostrophes in this name. If it ever refuses one, use **`DOrloApps`**. This name is public, and it's what people will see as the maker of the app.
6. Add a **contact email** and **phone number**. Google verifies both. The email is shown publicly on the store page, so consider a separate address just for your apps.
7. **Verify your identity**: Google asks for a photo of a government ID. It usually takes from a few hours to a few days.
8. **Verify an Android device**: install the **Google Play Console** app on your phone and sign in when asked. Google uses this to confirm you have a real Android device.

You'll get an email when the account is ready.

## 2. Make the repository public (you approve, then it can be done for you)

Google needs a public web page for the privacy policy. The simplest is this repository's [PRIVACY.md](../PRIVACY.md), which works once the GitHub repository is public:

`https://github.com/DAVIDMO-ArchITech/DOrlos-PDF-Markup-Pro-Android/blob/main/PRIVACY.md`

## 3. Create the app in Play Console

**Home → Create app**

| Field | Enter |
|---|---|
| App name | `PDF Markup Pro` (the developer name *D.Orlo's Apps* appears under it automatically) |
| Default language | English (United States) |
| App or game | App |
| Free or paid | **Free.** A free app can never be changed to paid later. |
| Declarations | Tick both (developer policies and US export laws) |

## 4. Fill in "App content" (Policy → App content)

Play Console shows these as a to-do list on the dashboard. Answers for this app:

| Section | Answer |
|---|---|
| **Privacy policy** | The PRIVACY.md link above |
| **App access** | All functionality is available without any special access |
| **Ads** | No, my app does not contain ads |
| **Content rating** | Start the questionnaire. Email: your contact email. Category: **All other app types**. Answer **No** to every question (violence, sexual content, language, controlled substances, gambling, user interaction or sharing between users, location sharing, digital purchases). Expected rating: Everyone / PEGI 3. |
| **Target audience and content** | Age groups: **18 and over** (or 13+). Not choosing under-13 avoids the extra Families policy, and the app isn't made for children. "Could your store listing unintentionally appeal to children?" No. |
| **News app** | No |
| **Data safety** | See below |
| **Government app** | No |
| **Financial features** | My app doesn't provide any financial features |
| **Health** | My app does not have any health features |
| **Advertising ID** | No, the app does not use an advertising ID |

### Data safety answers

- *Does your app collect or share any of the required user data types?* **No.**
  This is accurate: the app has no internet permission, so nothing leaves the phone. Google's definition of "collected" means sent off the device; files that are only opened and changed on the phone don't count.
- Google then shows a summary that reads **"No data collected"** and **"No data shared with third parties"**. Submit it.

## 5. Store listing (Grow users → Store presence → Main store listing)

Everything is ready in [store/LISTING.md](../store/LISTING.md): name, short and full description, category, and which image goes where.

- App icon: `store/icon-512.png`
- Feature graphic: `store/feature-graphic-1024x500.png`
- Phone screenshots: `store/screenshots/01-markup.png` to `07-dark.png` (1080 × 1920)
- Tablet screenshots are optional; skip them for now.

Under **Store settings** set the category to **Productivity** and add the contact email.

## 6. Closed test: 12 testers for 14 days (required)

Personal developer accounts created after November 2023 must run a closed test before the app can go public: **at least 12 testers must be opted in for at least 14 days in a row**.

1. **Find 12 people with Google accounts** (friends, family, co-workers) who use an Android phone. Ask them to keep the app installed and open it now and then for two weeks. Google looks for real use and asks about it later.
2. Play Console → **Test and release → Testing → Closed testing → Create track** (or use the default "Alpha").
3. **Testers** tab → **Create email list**, add the 12+ Gmail addresses, save, and tick the list. Set a feedback email or URL.
4. **Countries/regions** tab → add the countries where your testers live (or all).
5. **Create new release**:
   - When asked about app signing, choose **Use Google-generated key** (Play App Signing; see the note below).
   - Upload `DOrlos-PDF-Markup-Pro-Android-v1.1.0.aab` from the GitHub release (or build it, see step 9).
   - Release name: `1.1.0`. Release notes: `First release on Google Play: read, mark up, sign, redact and organize PDFs, OCR for scans, and convert to Word and Excel.`
   - **Next → Save → Send for review**.
6. The first review usually takes from a few hours to a few days. When it's approved, copy the **opt-in link** from the Testers tab and send it to your testers. Each tester taps it, taps **Become a tester**, then installs the app from Google Play.
7. Wait **14 full days** from when the 12th tester opted in. The dashboard shows the count and the days.

## 7. Apply for production access

When the 14 days are up, the dashboard shows **Apply for production**. Google asks a few short questions:

- How you recruited testers, and how easy it was
- What feedback you got and what you changed
- Who the app is for and what makes it useful
- How many installs you expect in the first year

Answer honestly and in plain words. A review takes up to about a week. If Google asks for more testing, keep the closed test running and apply again.

## 8. Publish to production

**Test and release → Production → Create new release → Add from library**, pick the same 1.1.0 build, choose countries, and **Send for review**. When it's approved, the app is live and people can find it in Google Play. You can choose **Managed publishing** if you'd like to press the final "Publish" button yourself after approval.

---

## Signing keys: what to keep safe

- The release builds are signed with the **upload key**: `C:\projects\_keys\DOrlos-PDF-Markup-Pro-Android-upload.jks`. Its passwords are in `keystore.properties` next to it.
- **Back up both files** somewhere safe outside this PC (a password manager or an encrypted USB stick). Never put them in git or share them.
- With **Play App Signing**, Google signs the copies people download from Play with its own key, and uses your upload key only to check that uploads really come from you. If the upload key is ever lost, Google support can reset it.
- Because Google signs Play copies with a different key, **the GitHub APK and the Play version can't update each other.** Someone switching from one to the other uninstalls the first one. Their recent-files list and saved signatures are lost, but their PDFs are not, because those are ordinary files.

## 9. Each update after that

1. Raise `versionCode` (by 1) and `versionName` in `app/build.gradle.kts`. Google refuses a build whose versionCode was already used.
2. Build:
   ```bash
   ./gradlew bundleRelease assembleRelease
   ```
   The AAB is `app/build/outputs/bundle/release/app-release.aab`; the APK for GitHub is `app/build/outputs/apk/release/app-release.apk`.
3. Play Console → **Production → Create new release**, upload the AAB, add release notes, **Send for review**. Updates are usually reviewed within a day or two.

## What the app already meets

| Google Play requirement | Status |
|---|---|
| Android App Bundle (.aab) for new apps | ✅ built and signed with the upload key |
| Target API level (Android 16, API 36) | ✅ `targetSdk = 36` |
| 64-bit native code | ✅ arm64-v8a and x86_64 (plus armeabi-v7a for older phones) |
| 16 KB memory page support | ✅ native libraries are stored uncompressed and aligned |
| No broad storage permission (`MANAGE_EXTERNAL_STORAGE`) | ✅ no permissions at all; files come through Android's file picker and Open with |
| No photo and video permission | ✅ uses Android's photo picker |
| Privacy policy | ✅ PRIVACY.md (needs the repository to be public) |
| Data safety: no data collected | ✅ no internet permission; backup and device transfer turned off |
| No other apps' names, logos or look in the listing | ✅ |
| Icon 512 × 512, feature graphic 1024 × 500, 2–8 phone screenshots | ✅ in `store/` |
