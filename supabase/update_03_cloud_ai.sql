-- Update 03: cloud AI. Rate card and health tables, instant trigger and a one-minute schedule.
create table if not exists public.rates (
  name  text primary key,
  value numeric
);
alter table public.rates enable row level security;
create policy rates_read on public.rates for select to authenticated using (true);
create policy rates_manage on public.rates for all to authenticated using (public.is_manager()) with check (public.is_manager());
insert into public.rates (name) values
  ('Precision Press Smooth'),
  ('Precision Press Textured'),
  ('Handmade Single Tone'),
  ('Handmade Wild Colors'),
  ('Wirecut KilnEdge'),
  ('Handmade Linear'),
  ('Flexible Brick Tile'),
  ('Elevation Bricks'),
  ('Capsule Brick'),
  ('Clay Breeze Blocks'),
  ('Facade Panel'),
  ('Designer Clay Ceiling'),
  ('Mangalore Pressed'),
  ('Pressed Floor Tile'),
  ('Hexagonal Clay Floor Tile'),
  ('Wastage %'),
  ('GST %'),
  ('Transport per sq ft'),
  ('Installation per sq ft')
on conflict (name) do nothing;

create table if not exists public.health (
  name       text primary key,
  last_run   timestamptz,
  last_ok    timestamptz,
  last_error text,
  processed  int,
  ai_ready   boolean
);
alter table public.health enable row level security;
create policy health_read on public.health for select to authenticated using (true);

create extension if not exists pg_net;
create extension if not exists pg_cron;

-- Wake the cloud AI the moment a call or message arrives
create or replace function public.wake_cloud_ai() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  perform net.http_post(url := 'https://ttdqcqzdfpqlonbiftwg.supabase.co/functions/v1/urbanclay-ai', body := '{"task":"process"}'::jsonb,
                        headers := '{"Content-Type":"application/json"}'::jsonb, timeout_milliseconds := 1000);
  return null;
end $$;

create trigger interactions_wake_cloud_ai
  after insert on public.interactions
  for each statement execute function public.wake_cloud_ai();

-- Every minute: reply alerts, promises, confirmed cards, and anything missed
select cron.schedule('urbanclay-ai-every-minute', '* * * * *',
  $cron$ select net.http_post(url := 'https://ttdqcqzdfpqlonbiftwg.supabase.co/functions/v1/urbanclay-ai', body := '{"task":"tick"}'::jsonb,
         headers := '{"Content-Type":"application/json"}'::jsonb, timeout_milliseconds := 1000) $cron$);
