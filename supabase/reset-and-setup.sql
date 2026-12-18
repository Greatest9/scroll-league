-- ⚠️ DESTRUCTIVE — ScrollLeague fresh start.
-- Run this ONCE in Supabase SQL Editor on the restarted project.
-- It deletes every user table and function in the public schema, removes
-- leftover template triggers on auth.users, then builds the ScrollLeague schema.
-- Re-running it is safe: it wipes first, then recreates.

-- 1. Drop all user tables in public (cascades policies, views, constraints).
do $$
declare t record;
begin
  for t in select tablename from pg_tables where schemaname = 'public' loop
    execute format('drop table if exists public.%I cascade', t.tablename);
  end loop;
end $$;

-- 2. Drop all user functions in public (old template RPCs, trigger functions).
do $$
declare f record;
begin
  for f in
    select p.oid, p.proname, pg_get_function_identity_arguments(p.oid) as args
    from pg_proc p
    where p.pronamespace = 'public'::regnamespace
  loop
    execute format('drop function if exists public.%I(%s) cascade', f.proname, f.args);
  end loop;
end $$;

-- 3. Old templates often leave triggers on auth.users pointing at dropped
--    functions/tables. Remove them so anonymous sign-in stays clean.
do $$
declare tr record;
begin
  for tr in
    select tgname
    from pg_trigger
    where tgrelid = 'auth.users'::regclass and not tgisinternal
  loop
    execute format('drop trigger if exists %I on auth.users', tr.tgname);
  end loop;
end $$;

-- 4. ScrollLeague v0.1 schema.
create table groups (id uuid primary key default gen_random_uuid(), join_code text unique not null);
create table members (
  id uuid primary key default gen_random_uuid(),
  auth_uid uuid unique not null,
  group_id uuid not null references groups,
  name text not null);
create table daily_usage (
  member_id uuid references members, day date,
  instagram_s int default 0, tiktok_s int default 0, whatsapp_s int default 0,
  youtube_s int default 0, shorts_s int default 0,
  detection_off boolean default true,
  score_s int generated always as (
    instagram_s + tiktok_s + whatsapp_s +
    case when detection_off then youtube_s else shorts_s end) stored,
  primary key (member_id, day));

alter table groups enable row level security;
alter table members enable row level security;
alter table daily_usage enable row level security;

create function my_group() returns uuid language sql stable security definer set search_path = public
as $$ select group_id from members where auth_uid = auth.uid() $$;

create policy members_read on members for select using (group_id = my_group());
create policy usage_read on daily_usage for select
  using (member_id in (select id from members where group_id = my_group()));

create function join_group(p_code text, p_name text) returns void
language plpgsql security definer set search_path = public as $$
declare g uuid;
begin
  if auth.uid() is null then raise exception 'not signed in'; end if;
  select id into g from groups where join_code = p_code;
  if g is null then insert into groups(join_code) values (p_code) returning id into g; end if;
  insert into members(auth_uid, group_id, name) values (auth.uid(), g, p_name)
  on conflict (auth_uid) do update set group_id = excluded.group_id, name = excluded.name;
end $$;

create function upsert_daily(
  p_day date, p_ig int, p_tt int, p_wa int, p_yt int,
  p_shorts int default 0, p_detection_off boolean default true) returns void
language plpgsql security definer set search_path = public as $$
declare m uuid;
begin
  select id into m from members where auth_uid = auth.uid();
  if m is null then raise exception 'not a member'; end if;
  if p_day < current_date - 10 or p_day > current_date + 1 then raise exception 'bad day'; end if;
  if least(p_ig, p_tt, p_wa, p_yt, p_shorts) < 0 or greatest(p_ig, p_tt, p_wa, p_yt) > 86400
    then raise exception 'bad values'; end if;
  if p_shorts > p_yt then raise exception 'bad shorts'; end if;
  insert into daily_usage(member_id, day, instagram_s, tiktok_s, whatsapp_s, youtube_s, shorts_s, detection_off)
  values (m, p_day, p_ig, p_tt, p_wa, p_yt, p_shorts, p_detection_off)
  on conflict (member_id, day) do update set
    instagram_s = greatest(daily_usage.instagram_s, excluded.instagram_s),
    tiktok_s    = greatest(daily_usage.tiktok_s, excluded.tiktok_s),
    whatsapp_s  = greatest(daily_usage.whatsapp_s, excluded.whatsapp_s),
    youtube_s   = greatest(daily_usage.youtube_s, excluded.youtube_s),
    shorts_s    = greatest(daily_usage.shorts_s, excluded.shorts_s),
    detection_off = daily_usage.detection_off or excluded.detection_off;
end $$;

create function leaderboard(p_week_start date) returns table(name text, avg_score numeric, days int)
language sql security definer set search_path = public as $$
  select m.name, round(avg(d.score_s)), count(*)::int
  from members m join daily_usage d on d.member_id = m.id
  where m.group_id = my_group() and d.day >= p_week_start and d.day < p_week_start + 7
  group by m.id, m.name order by 2 $$;

revoke execute on function join_group, upsert_daily, leaderboard, my_group from public;
grant execute on function join_group, upsert_daily, leaderboard, my_group to authenticated;

-- 5. Confirm what you ended up with.
select tablename from pg_tables where schemaname = 'public' order by 1;
