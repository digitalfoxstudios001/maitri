# Maitri (मैत्री)

Native Android community app for Buddhist friendship, culture, places and a custom calendar.

## Stack
- Kotlin + Jetpack Compose + Material 3
- Supabase Auth, PostgreSQL and Storage
- Google Identity Credential Manager
- Android 8.0+ (API 26)

## Supabase project
- URL: https://jzvatswcilqywrkmwsro.supabase.co
- Project reference: jzvatswcilqywrkmwsro
- Uses a publishable key only; never put a service-role key in the app.

## Google OAuth setup
1. Create a Google OAuth client of type Web application in Google Cloud Console.
2. Enable Google under Supabase Authentication > Providers and configure the Web client ID and client secret.
3. Create an Android OAuth client for package `in.digitalfoxstudio.maitri` using the SHA-1 certificate for each signing key.
4. Add the Web client ID as the GitHub Actions repository secret `GOOGLE_WEB_CLIENT_ID`.
5. Configure the Supabase Google provider redirect URL as specified in the Supabase dashboard.

Until the OAuth client ID and provider configuration are supplied, the login screen displays a clear setup message.

## Build
Requires JDK 17 and Android SDK 35:
`gradle assembleDebug`

GitHub Actions builds a debug APK on pushes, pull requests and manual dispatch.

## Product scope
Maitri is completely separate from Biz FOX ERP. Planned modules: profiles, friend requests, posts, private chat, Buddhist places and a Hindi/English/Pali Buddhist calendar. No Panchang or astrology features.


Initial Android scaffold is committed; check the Actions tab for the CI build result.
