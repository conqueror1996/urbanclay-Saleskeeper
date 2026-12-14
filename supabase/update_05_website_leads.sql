-- Update 05: website enquiries (claytile.in forms) flow into the sales app.
-- The website calls submit_web_lead() with the public (publishable) key. No secret is needed on the website.

-- 1. New conversation type
alter table public.interactions drop constraint if exists interactions_kind_check;
alter table public.interactions add constraint interactions_kind_check
  check (kind in ('call', 'voice_note', 'wa_message', 'wa_reply', 'wa_export', 'web_lead'));

-- 2. Simple settings (who gets website leads)
create table if not exists public.settings (
  key    text primary key,
  value  text
);
alter table public.settings enable row level security;
drop policy if exists settings_read on public.settings;
create policy settings_read on public.settings for select to authenticated using (true);
drop policy if exists settings_manage on public.settings;
create policy settings_manage on public.settings for all to authenticated
  using (public.is_manager()) with check (public.is_manager());
insert into public.settings (key, value) values ('web_lead_owner', 'iamrichie44@gmail.com')
  on conflict (key) do nothing;

-- 3. The website's entry point
create or replace function public.submit_web_lead(lead jsonb) returns uuid
language plpgsql security definer set search_path = public as $$
declare
  v_phone   text := right(regexp_replace(coalesce(lead->>'phone', lead->>'contact', ''), '\D', '', 'g'), 10);
  v_email   text := left(nullif(trim(coalesce(lead->>'email', '')), ''), 120);
  v_name    text := left(nullif(trim(coalesce(lead->>'name', '')), ''), 80);
  v_owner   uuid;
  v_client  public.clients%rowtype;
  v_recent  uuid;
  v_id      uuid;
  v_body    text;
begin
  if length(v_phone) < 10 then v_phone := null; end if;
  if v_phone is null and (v_email is null or position('@' in v_email) = 0) then
    raise exception 'phone or email required';
  end if;
  -- flood guard: the website never sends more than this
  if (select count(*) from public.interactions where kind = 'web_lead' and created_at > now() - interval '10 minutes') >= 40 then
    raise exception 'too many enquiries, try again later';
  end if;

  select t.id into v_owner from public.team t join auth.users u on u.id = t.id
   where lower(u.email) = lower((select value from public.settings where key = 'web_lead_owner')) limit 1;
  if v_owner is null then
    select id into v_owner from public.team where role = 'manager' order by created_at limit 1;
  end if;

  if v_phone is not null then
    select * into v_client from public.clients where phone = v_phone;
  end if;
  if v_client.id is null then
    insert into public.clients (phone, name, client_type, city, owner_id)
    values (v_phone, coalesce(v_name, v_email), left(nullif(lead->>'role', ''), 40), left(nullif(lead->>'city', ''), 60), v_owner)
    returning * into v_client;
  elsif v_client.blocked then
    return null;
  end if;

  -- same person submitting twice within 10 minutes: keep one
  select id into v_recent from public.interactions
   where client_id = v_client.id and kind = 'web_lead' and created_at > now() - interval '10 minutes' limit 1;
  if v_recent is not null then return v_recent; end if;

  v_body := left(concat_ws(E'\n',
    'Website enquiry form on claytile.in' || coalesce(' (' || nullif(lead->>'form', '') || ')', ''),
    'Name: ' || v_name,
    'Role: ' || nullif(lead->>'role', ''),
    'Firm: ' || nullif(lead->>'firmName', ''),
    'City: ' || nullif(lead->>'city', ''),
    'Phone: ' || v_phone,
    'Email: ' || v_email,
    'Product: ' || nullif(lead->>'product', ''),
    'Quantity: ' || nullif(lead->>'quantity', ''),
    'Timeline: ' || nullif(lead->>'timeline', ''),
    case when (lead->>'isSampleRequest')::text = 'true' then 'Asked for samples: ' || coalesce(nullif(lead->>'sampleItems', ''), 'yes') end,
    'Address: ' || nullif(lead->>'address', ''),
    'Message: ' || nullif(lead->>'notes', ''),
    'Page: ' || nullif(lead->>'page', '')
  ), 4000);

  insert into public.interactions (client_id, salesperson_id, kind, direction, phone, contact_name, body, status, occurred_at)
  values (v_client.id, coalesce(v_client.owner_id, v_owner), 'web_lead', 'in', v_phone, v_name, v_body, 'uploaded', now())
  returning id into v_id;
  return v_id;
end $$;

revoke all on function public.submit_web_lead(jsonb) from public;
grant execute on function public.submit_web_lead(jsonb) to anon, authenticated;
