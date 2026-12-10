# VidVault

Android app (Kotlin + Jetpack Compose) that collects the videos you generated on grok.com into a local, searchable library.

## Features
- **Sync**: sign in to grok.com (email + password) in an in-app browser. While you browse your generated media, the app captures every video the site loads (URL, prompt, thumbnail, date).
- **Auto tagging**: keywords and namespaced metatags (`style:anime`, `setting:forest`, `camera:drone`, `length:short`…) are extracted from each prompt. You can add or remove tags manually.
- **Filtering**: full-text search, tag chips (match all / any), sort, date range, downloaded/online, favourites, folders.
- **Folders**: auto folders grouped by metatag type, plus manual folders.
- **Downloads**: saved to `Android/data/com.vidvault/files/library/<folder>/`, filed by your folder or the video's first metatag.
- **Editor**: pick clips, reorder, trim each one, and export a single MP4 with automatic fades at each cut to `Movies/VidVault`.

## Build
GitHub Actions builds an installable APK on every push (Actions → *Build APK* → artifact `vidvault-apk`).
Locally: `gradle :app:assembleRelease` with the Android SDK installed.

## Limitations
- grok.com has no public API for your history. Capture depends on the JSON the website loads; if xAI changes it, update the key lists in `grok/GrokCapture.kt`. Automated access may conflict with xAI's terms.
- Google sign-in does not work inside an app WebView. Use an email/password Grok login.
- Transitions are fade-through-black (Media3 can't overlap clips). Audio is not faded.
