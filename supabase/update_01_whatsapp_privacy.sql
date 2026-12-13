-- Update 01: WhatsApp privacy ("Not a client") and "Add client".
-- Only needed if you ran schema.sql BEFORE this update. New installs already include it.
-- Paste into Supabase > SQL Editor > New query > Run.

alter table public.clients add column if not exists blocked boolean not null default false;

drop policy if exists clients_add on public.clients;
create policy clients_add on public.clients for insert
  with check (owner_id = auth.uid());
