# SAFEGO Google Play purchase verification

This Edge Function verifies a Google Play subscription with the Google Play Developer API before writing the entitlement. The Android app must never write to `safego_user_entitlements` directly.

## Fixed identifiers

- Android application ID: `de.safego.app`
- Subscription product ID: `safego_family_premium_monthly`
- Supabase function: `verify-google-play`

The Android Billing flow must pass the signed-in Supabase user's UUID as Google Play's `obfuscatedAccountId`. The function checks Google's returned `externalAccountIdentifiers.obfuscatedExternalAccountId` against the authenticated Supabase user before granting access.

## Required server secret

After a Google Play Developer account and the subscription product exist, create a Google Cloud service account, grant it access to the app in Play Console, and download its JSON key. Never commit that key or put it in the Android app.

Set the complete service-account JSON as a Supabase Edge Function secret:

```sh
supabase secrets set GOOGLE_PLAY_SERVICE_ACCOUNT_JSON='{"type":"service_account",...}'
```

Supabase provides `SUPABASE_URL`, `SUPABASE_ANON_KEY`, and `SUPABASE_SERVICE_ROLE_KEY` to Edge Functions. The service-role key is used only inside this server function and must never be exposed to the client.

## Deploy

From the repository root, after installing the Supabase CLI and linking the existing project:

```sh
supabase login
supabase link --project-ref vrhcimoskcboptsuuwhl
supabase functions deploy verify-google-play
```

The function requires an authenticated Supabase user (Bearer access token). Its JSON request body is:

```json
{
  "productId": "safego_family_premium_monthly",
  "purchaseToken": "<Google Play purchase token>"
}
```

It verifies the token with Google Play, checks the product and account binding, then updates the caller's entitlement using the server-only service-role client. The raw purchase token is not stored; only its SHA-256 hash is saved in `external_subscription_id`.

## Current limitation

No real purchase can be completed until the Play Console app, subscription product, service account permissions, and Supabase secret are configured. Do not manually set a user's premium entitlement to bypass verification.
