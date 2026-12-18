-- Apply this in Supabase SQL Editor to switch scoring to "Shorts only".
-- Keeps existing rows. When detection is off, all YouTube still counts.

alter table daily_usage drop column if exists score_s;
alter table daily_usage add column score_s int generated always as (
  instagram_s + tiktok_s + whatsapp_s +
  case when detection_off then youtube_s else shorts_s end) stored;

drop function if exists upsert_daily(date, int, int, int, int);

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

revoke execute on function upsert_daily(date, int, int, int, int, int, boolean) from public;
grant execute on function upsert_daily(date, int, int, int, int, int, boolean) to authenticated;

-- Confirm the new score column and function.
select column_name, is_generated from information_schema.columns
where table_name = 'daily_usage' and column_name = 'score_s';
