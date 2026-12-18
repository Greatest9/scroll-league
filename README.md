# ScrollLeague v0.1

Friends compete on lowest screen time for Instagram, TikTok, WhatsApp and YouTube. See `ARCHITECTURE.md` for the full plan.

## In v0.1
- Join a group with a code and name (a new code creates the group)
- Reads screen time with Usage Access, syncs every 15 min and on demand
- Weekly leaderboard (lowest daily average first)
- All YouTube time counts (Shorts detection comes later)

## Not yet
Shorts detection, push notifications, permission alerts, PIN recovery, widget, Wrapped, hourly table.

## Setup
1. Create a Supabase project. Turn on Authentication > Sign In / Providers > Allow anonymous sign-ins.
2. Run `supabase/schema.sql` in the SQL editor. For a fresh/clean database (removes all old tables), run `supabase/reset-and-setup.sql` instead.
3. Create `local.properties` in the project root:
   ```
   SUPABASE_URL=https://YOUR-PROJECT.supabase.co
   SUPABASE_ANON_KEY=your-anon-key
   ```
4. Open the folder in Android Studio (it creates the Gradle wrapper), then run on a phone.
5. Tap "Open settings", allow Usage Access for ScrollLeague, come back and tap "I turned it on".
6. Compare the numbers with Digital Wellbeing.

This version has not been compiled yet. Expect small build fixes (plugin versions especially).
