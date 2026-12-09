# Birthday and anniversary greeting dispatch

The `send-greetings` Edge Function sends a push notification to a member's accepted friends on the member's birthday or anniversary, using that member's IANA timezone. Both greeting types are opt-in and default to off. A delivery ledger prevents repeat sends to the same friend for the same event/year.

## Required Edge Function secrets

Set these in Supabase Edge Function secrets before deploying:
- `MAITRI_CRON_SECRET`: a long random value used only by the scheduler.
- `FIREBASE_SERVICE_ACCOUNT_JSON`: the Firebase service-account JSON already used by `notify-user` (do not commit it).
- `SUPABASE_URL` and `SUPABASE_SERVICE_ROLE_KEY` are provided by Supabase.

Deploy `send-greetings` with JWT verification disabled only because it authenticates each request using `x-maitri-cron-secret`. Never expose the cron secret in the Android app.

## Scheduling

Enable the Supabase `pg_cron` and `pg_net` extensions. Store the function URL and cron secret in Vault, then schedule hourly (the function checks each profile against its own local calendar date; hourly execution ensures dates are covered across timezones):

```sql
select vault.create_secret('https://YOUR_PROJECT_REF.supabase.co/functions/v1/send-greetings', 'maitri_greetings_url');
select vault.create_secret('YOUR_LONG_RANDOM_SECRET', 'maitri_greetings_secret');

select cron.schedule(
  'maitri-daily-greetings',
  '0 * * * *',
  $$ select net.http_post(
    url := (select decrypted_secret from vault.decrypted_secrets where name = 'maitri_greetings_url'),
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-maitri-cron-secret', (select decrypted_secret from vault.decrypted_secrets where name = 'maitri_greetings_secret')
    ),
    body := '{}'::jsonb
  ); $$
);
```

Run the migration before deploying/scheduling. Do not enable the schedule until the Edge Function secrets are configured and an authenticated test invocation succeeds. The profile preference UI must write `receive_birthday_greetings`, `receive_anniversary_greetings`, and `timezone_name`; until that UI is merged, all greeting preferences remain safely off.
