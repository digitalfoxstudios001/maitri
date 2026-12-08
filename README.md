# Maitri

A Buddhist community app built with native Android (Kotlin + Jetpack Compose) and Supabase.

## Current development stage

- Premium Hindi/English/Pāli branded sign-in screen.
- Email one-time password (OTP) sign-in through Supabase Auth.
- Six-digit code verification and encrypted session storage using Android Keystore.
- Google sign-in is intentionally deferred until the email-based flow is complete.
- Social feed, friends, messaging, Buddhist places, and the custom calendar are planned modules and are not yet complete.

## Supabase email OTP setup

Email authentication is enabled by default in Supabase. To send a six-digit code instead of a magic link:

1. Open Supabase Dashboard → Authentication → Email Templates.
2. Open the **Magic Link** template.
3. Set the message body to include the OTP token variable, for example:

```html
<h2>Your Maitri verification code</h2>
<p>Enter this one-time code in Maitri:</p>
<h1>{{ .Token }}</h1>
<p>If you did not request this code, you can ignore this email.</p>
```

4. Save the template. Do not share your project secret/service-role key with the app.

The Android app uses the project's publishable key and calls Supabase Auth's email OTP endpoints. Supabase RLS policies remain responsible for data access.

## Build

The GitHub Actions workflow builds a debug APK on pushes to `main` and uploads it as the `maitri-debug-apk` artifact when the build succeeds.
