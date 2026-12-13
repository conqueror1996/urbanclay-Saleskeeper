-- UrbanClay Sales: database schema
-- Paste this whole file into Supabase > SQL Editor > New query > Run.
-- Safe to run once on a new project.

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------
-- Team: one row per salesperson or manager (linked to their login)
-- ---------------------------------------------------------------
create table if not exists public.team (
  id          uuid primary key references auth.users(id) on delete cascade,
  name        text not null,
  phone       text,
  role        text not null default 'sales' check (role in ('sales', 'manager')),
  created_at  timestamptz not null default now()
);

create or replace function public.is_manager() returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.team where id = auth.uid() and role = 'manager');
$$;

-- ---------------------------------------------------------------
-- Clients
-- ---------------------------------------------------------------
create table if not exists public.clients (
  id               uuid primary key default gen_random_uuid(),
  phone            text unique,              -- last 10 digits, e.g. 9820012345
  name             text,
  client_type      text,                     -- homeowner, architect, builder, commercial, contractor
  city             text,
  owner_id         uuid references public.team(id),
  zoho_id          text,
  stage            text not null default 'Enquiry',
  lead_score       int,
  heat             text check (heat in ('hot', 'warm', 'cold')),
  last_contact_at  timestamptz,
  blocked          boolean not null default false,  -- "Not a client": never capture, messages deleted
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now()
);

-- ---------------------------------------------------------------
-- Interactions: every call, voice note and WhatsApp message
-- ---------------------------------------------------------------
create table if not exists public.interactions (
  id              uuid primary key default gen_random_uuid(),
  client_id       uuid references public.clients(id) on delete cascade,
  salesperson_id  uuid not null references public.team(id),
  kind            text not null check (kind in ('call', 'voice_note', 'wa_message', 'wa_reply', 'wa_export')),
  direction       text not null default 'in' check (direction in ('in', 'out')),
  phone           text,
  contact_name    text,
  body            text,                      -- message text (WhatsApp) or exported chat text
  audio_path      text,                      -- path in the 'inbox' storage bucket while waiting
  duration_sec    int,
  occurred_at     timestamptz not null default now(),
  status          text not null default 'new'
                  check (status in ('new', 'uploaded', 'processing', 'ready', 'failed', 'done')),
  transcript      text,
  error           text,
  created_at      timestamptz not null default now()
);
create index if not exists interactions_status_idx on public.interactions (status, created_at);
create index if not exists interactions_client_idx on public.interactions (client_id, occurred_at desc);

-- ---------------------------------------------------------------
-- Call cards: the AI's analysis of a call or voice note
-- ---------------------------------------------------------------
create table if not exists public.call_cards (
  id               uuid primary key default gen_random_uuid(),
  interaction_id   uuid unique references public.interactions(id) on delete cascade,
  client_id        uuid references public.clients(id) on delete cascade,
  salesperson_id   uuid references public.team(id),
  card             jsonb not null,           -- full structured sales note
  summary          text,
  heat             text,
  score            int,
  next_action      text,
  next_action_due  date,
  suggested_stage  text,
  confirmed        boolean not null default false,
  confirmed_at     timestamptz,
  zoho_synced_at   timestamptz,
  created_at       timestamptz not null default now()
);

-- ---------------------------------------------------------------
-- Requirement profile per client (grows with each call)
-- ---------------------------------------------------------------
create table if not exists public.requirements (
  client_id   uuid primary key references public.clients(id) on delete cascade,
  profile     jsonb not null default '{}'::jsonb,
  ask_next    text[] not null default '{}',
  updated_at  timestamptz not null default now()
);

-- ---------------------------------------------------------------
-- Promises made by us or by the client
-- ---------------------------------------------------------------
create table if not exists public.promises (
  id                  uuid primary key default gen_random_uuid(),
  client_id           uuid references public.clients(id) on delete cascade,
  by_party            text not null check (by_party in ('us', 'client')),
  what                text not null,
  due_date            date,
  done                boolean not null default false,
  source_interaction  uuid references public.interactions(id) on delete set null,
  created_at          timestamptz not null default now()
);

-- ---------------------------------------------------------------
-- Alerts: waiting-for-reply, overdue, promise due
-- ---------------------------------------------------------------
create table if not exists public.alerts (
  id               uuid primary key default gen_random_uuid(),
  client_id        uuid references public.clients(id) on delete cascade,
  salesperson_id   uuid references public.team(id),
  kind             text not null check (kind in ('waiting_reply', 'overdue', 'promise_due')),
  question         text,
  suggested_reply  text,
  waiting_since    timestamptz,
  status           text not null default 'open' check (status in ('open', 'handled', 'snoozed')),
  snoozed_until    timestamptz,
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now()
);
create unique index if not exists alerts_one_open_per_kind
  on public.alerts (client_id, kind) where status <> 'handled';

-- ---------------------------------------------------------------
-- Row-level security: salespeople see their own clients, managers see all.
-- The office AI worker uses the service key and is not limited by these rules.
-- ---------------------------------------------------------------
alter table public.team          enable row level security;
alter table public.clients       enable row level security;
alter table public.interactions  enable row level security;
alter table public.call_cards    enable row level security;
alter table public.requirements  enable row level security;
alter table public.promises      enable row level security;
alter table public.alerts        enable row level security;

create policy team_read on public.team for select
  using (id = auth.uid() or public.is_manager());

create policy clients_read on public.clients for select
  using (owner_id = auth.uid() or public.is_manager());
create policy clients_edit on public.clients for update
  using (owner_id = auth.uid() or public.is_manager());
create policy clients_add on public.clients for insert
  with check (owner_id = auth.uid());

create policy interactions_read on public.interactions for select
  using (salesperson_id = auth.uid() or public.is_manager());
create policy interactions_add on public.interactions for insert
  with check (salesperson_id = auth.uid());

create policy cards_read on public.call_cards for select
  using (salesperson_id = auth.uid() or public.is_manager());
create policy cards_edit on public.call_cards for update
  using (salesperson_id = auth.uid() or public.is_manager());

create policy req_read on public.requirements for select
  using (exists (select 1 from public.clients c where c.id = client_id
                 and (c.owner_id = auth.uid() or public.is_manager())));

create policy promises_read on public.promises for select
  using (exists (select 1 from public.clients c where c.id = client_id
                 and (c.owner_id = auth.uid() or public.is_manager())));
create policy promises_edit on public.promises for update
  using (exists (select 1 from public.clients c where c.id = client_id
                 and (c.owner_id = auth.uid() or public.is_manager())));

create policy alerts_read on public.alerts for select
  using (salesperson_id = auth.uid() or public.is_manager());
create policy alerts_edit on public.alerts for update
  using (salesperson_id = auth.uid() or public.is_manager());

-- ---------------------------------------------------------------
-- Storage: a private 'inbox' bucket. Phones upload recordings here;
-- the office worker downloads, archives on the office PC, then deletes.
-- ---------------------------------------------------------------
insert into storage.buckets (id, name, public)
values ('inbox', 'inbox', false)
on conflict (id) do nothing;

create policy inbox_upload on storage.objects for insert to authenticated
  with check (bucket_id = 'inbox' and (storage.foldername(name))[1] = auth.uid()::text);

-- ---------------------------------------------------------------
-- Live updates to phones (call cards and alerts appear instantly)
-- ---------------------------------------------------------------
alter publication supabase_realtime add table public.call_cards;
alter publication supabase_realtime add table public.alerts;
