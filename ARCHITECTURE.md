# Scroll Competition App: Architecture

## 1. Product rules
- Android only, sideloaded APK. Friends join a group with a code and a display name.
- Timezone for all days and weeks: `Africa/Lagos`. Days run midnight to midnight, weeks Monday to Sunday.
- Daily score (lower is better):
  `instagram + tiktok + whatsapp + (if detection_off then youtube else shorts)`
- Long YouTube videos (lectures) count 0 while detection works.
- If Shorts detection was off at any point in a day, all YouTube time that day counts.
- Weekly champion: lowest daily average. A day with no Usage Access or no data makes that member ineligible.
- The champion gets a badge and sets next week’s forfeit.

## 2. Stack
- App: Kotlin, Jetpack Compose, Room, WorkManager, Glance (widget). `minSdk 29`.
- Backend: Supabase (anonymous auth, Postgres, RLS, Edge Functions, pg_cron).
- Push: Firebase Cloud Messaging (HTTP v1).

```
UsageStats ──┐
Shorts svc ──┴─> Room ─> SyncWorker ─> Supabase ─> Edge Function ─> FCM
                                                                     │
                          App UI + widget <─ local cache <───────────┘
```

## 3. Tracked packages
| App | Packages |
|---|---|
| Instagram | `com.instagram.android`, `com.instagram.lite` |
| TikTok | `com.zhiliaoapp.musically`, `com.ss.android.ugc.trill`, `com.zhiliaoapp.musically.go` |
| WhatsApp | `com.whatsapp`, `com.whatsapp.w4b` |
| YouTube | `com.google.android.youtube` |

## 4. Android modules
```
data/      Room, Supabase client, repository
usage/     UsageReader
shorts/    ShortsService
sync/      SyncWorker, PermissionChecker
push/      MessagingService
ui/        Onboarding, Leaderboard, MemberDetail, Settings
widget/    Glance widget
```

**UsageReader**
- Use `queryEvents`, not `queryUsageStats` (its daily buckets don’t line up with your midnight).
- Pair `ACTIVITY_RESUMED` with `ACTIVITY_PAUSED`/`STOPPED` per activity, and merge overlaps per app.
- Close open sessions on `SCREEN_NON_INTERACTIVE`. Split sessions at midnight.
- Recompute today and the previous 2 days on each sync. Android only keeps events for a few days.

**ShortsService (AccessibilityService)**
- Listen to YouTube events only. Enable `flagReportViewIds` and `flagIncludeNotImportantViews`.
- Throttle checks to one per 500 ms. Don’t debounce, or constant events will postpone the check forever.
- Candidate view IDs (unverified): `reel_recycler`, `reel_watch_fragment_root`, `reel_player_page_container`, all prefixed `com.google.android.youtube:id/`. Log the real ones on your phone.
- While in Shorts, tick every second. Stop when the screen is off, the active window isn’t YouTube, or the player is gone.
- Cap `shorts` at `youtube` for each day.

**SyncWorker**
- Every 15 minutes, plus on app open and on push.
- Reads usage, checks permissions (Usage Access, Accessibility, Notifications), upserts.
- Once detection is off for a day, the flag stays on for that day.

## 5. Database
```sql
groups(id uuid pk, name text, join_code text unique, forfeit text)

members(id uuid pk default gen_random_uuid(), auth_uid uuid unique,
  group_id uuid references groups, name text, pin_hash text,
  usage_ok bool, a11y_ok bool, notif_ok bool,
  last_sync_at timestamptz, last_rank int)

device_tokens(member_id uuid pk references members, fcm_token text)

daily_usage(
  member_id uuid references members, day date,
  instagram_s int default 0, tiktok_s int default 0, whatsapp_s int default 0,
  youtube_s int default 0, shorts_s int default 0,
  detection_off bool default true, usage_missing bool default false,
  score_s int generated always as (
    instagram_s + tiktok_s + whatsapp_s +
    case when detection_off then youtube_s else shorts_s end
  ) stored,
  primary key (member_id, day))

weekly_results(group_id uuid, week_start date, champion_id uuid,
  primary key (group_id, week_start))

notification_log(member_id uuid, kind text, sent_at timestamptz default now())
```

**Security**
- RLS on every table. Members read their own group and write only their own rows.
- `device_tokens` is readable only by its owner and the server.
- Join through an RPC, `join_group(code, name)`, so codes can’t be listed.
- Only Edge Functions write `weekly_results`, `notification_log` and `last_rank`.
- The Firebase service account lives in Supabase secrets, never in the APK.

## 6. Notifications
| Trigger | How | Message |
|---|---|---|
| Permission refused or turned off | Webhook on `members` | “Tunde turned off Usage Access” |
| No sync for 24 h | Hourly cron | “Tunde hasn’t synced since yesterday” |
| Overtaken | Webhook on `daily_usage` | “Ada just passed you” (max 2 a day) |
| Daily standings | Cron, 19:00 UTC (8 PM Lagos) | Your rank and the leader |
| Weekly champion | Cron, Monday 11:00 UTC | Champion and forfeit |

Send only on a change of state, and check `notification_log` to avoid repeats. A member who refuses at setup must still be able to finish joining, or nobody gets told.

## 7. Widget
Shows your rank, today’s score and the leader. It reads the local cache, and updates after each sync or push.

## 8. Build order
1. UsageReader with a debug screen. Compare against Digital Wellbeing.
2. Supabase schema, RLS, join flow, sync, leaderboard.
3. ShortsService. Test Shorts, long videos, screen off and app switching.
4. Permission reporting and FCM.
5. Cron jobs, weekly champion, forfeit screen.
6. Widget, then a signed APK.

Finish and test each step on a real phone before starting the next.

## 9. Known limits
- Android 13+ may require “Allow restricted settings” before a sideloaded app can use Accessibility.
- Battery savers can delay sync. Ask users to set the app to unrestricted.
- Scores come from the phone, so a modified APK could fake them. Fine for friends.
- Tell members at joining what gets uploaded and what triggers a group alert.

## 10. Reinstalling without losing data
Android doesn’t let an app offer a “keep data” button when it’s uninstalled. The fix is to keep the real data on the server and tie it to the person, not to the installation.

- Joining asks for a 4-6 digit recovery PIN, stored hashed in `members.pin_hash`.
- `auth_uid` is the current anonymous session. A reinstall gets a new one.
- RPC `reclaim_member(code, name, pin)` checks the PIN and moves `auth_uid` to the new session. The member keeps their history, badges and rank. Limit PIN attempts (for example 5 an hour).
- Saves go through RPC `upsert_daily(...)`, which merges instead of overwriting:
  seconds columns use `greatest(old, new)`, and `detection_off` and `usage_missing` are OR-ed. Reinstalling can’t erase Shorts time or reset a flag.
- Android’s own usage history survives uninstall, so the first sync after reinstalling refills the last few days from the OS.
- Reclaiming sends the group: “Tunde reinstalled the app”.
- Auto Backup is unreliable for sideloaded APKs, so don’t depend on it.

## 11. Loopholes and risks
**Cheating the numbers**
- Other profiles and clones: Samsung Dual Messenger, Secure Folder, work profiles and cloned apps live outside the main profile’s usage stats. They can’t be fully closed. Show each member’s total screen time and top 5 apps so the group can spot a gap.
- Web and mods: Instagram, TikTok or YouTube in Chrome, and modded clients (GBWhatsApp, Instander), aren’t in the tracked packages. Same mitigation. Optionally count browser time as a separate, visible line.
- A second phone can’t be detected. Store a device ID per member and alert the group when it changes.
- Clock and timezone changes: the server rejects days in the future or older than 10 days, and compares device time against server time on every sync.
- Modified APK or direct API calls: all writes go through RPCs with sanity checks (no more than 86,400 s a day, per-app total at most the day’s total). Never expose direct table writes. Never ship the `service_role` key.
- Muted notifications: check `areNotificationsEnabled()` and channel importance, not only the permission.

**Account security**
- PINs: use 6 digits, lock after 5 wrong attempts in an hour, and alert the group on failed attempts. A successful reclaim signs out the old session and says so.
- Join codes: 8+ characters, rate-limited, and the group creator can remove members.
- Test RLS with a second account. A member must not be able to read another group or write another person’s rows.

**Privacy**
- The Accessibility service listens to YouTube only. It never reads text on screen and never stores screen content.
- Show a plain screen at join listing everything uploaded and every group alert.
- Add “delete my data” and “leave group”.

**Operations**
- Back up the keystore in two places. Losing it means nobody can update the app.
- The Supabase free tier may not include automatic backups, and Wrapped needs a whole year. Export all tables weekly to a private repo or storage.
- Tecno, Infinix, Xiaomi and Samsung kill background apps. Add an onboarding step per brand (unrestricted battery, autostart).
- Gaps: Android only keeps usage events for a few days. If a phone is off longer, those days are missing, and missing days make that member ineligible.
- YouTube can be slightly undercounted when the screen is locked and unlocked without a new activity-resume event. v0.1 accepts this; do not use `queryUsageStats` as a fallback, its buckets do not line up with Lagos midnight and can overcount.
- Updates: the app checks a version number on Supabase and links to the new APK.
- Google’s developer verification for sideloaded apps reaches every country from January 2027. Register the app in the Android Developer Console, using a limited distribution account for a small group of friends.

**Fairness**
- Tiebreak: the lower score on the last day of the week wins.
- Late joiners are ineligible until their first full week.
- Forfeits must be opt-in and harmless.

## 12. Year-end Wrapped
History is kept for the whole year, so nothing is ever purged.

- `daily_usage` already holds per-app seconds for every day. Never delete rows.
- Add an hourly table for late-night stats:
  `hourly_usage(member_id, day, hour smallint, seconds int, primary key (member_id, day, hour))`
- Keep each week’s `weekly_results` row, including the forfeit that was set.
- A weekly job copies the finished week’s numbers into `weekly_results` so old weeks never change.
- The app also keeps a local copy of your own data and has an export button (JSON).

Wrapped stats, all computed from those tables:
- Total hours, daily average, best and worst day
- Top app, and how Shorts compare to long YouTube
- Latest night you were on your phone (hourly table)
- Longest streak under your own average
- Weeks won, and biggest comeback in a week
- Group ranking for the year

Build Wrapped last. It’s one SQL view plus a swipeable Compose screen, and it only needs the data the app is already collecting.
