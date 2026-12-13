-- Update 02: team invites. Add a person to team_invites; when their login is created
-- in Authentication > Users, they are linked to the team automatically.
create table if not exists public.team_invites (
  email text primary key,
  name  text not null,
  role  text not null default 'sales' check (role in ('sales', 'manager'))
);
alter table public.team_invites enable row level security;

create or replace function public.link_team_member() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into public.team (id, name, role)
  select new.id, i.name, i.role from public.team_invites i where lower(i.email) = lower(new.email)
  on conflict (id) do nothing;
  return new;
end $$;

create trigger on_auth_user_created_link_team
  after insert on auth.users for each row execute function public.link_team_member();

-- Example:
-- insert into public.team_invites (email, name, role) values ('rahul@urbanclay.in', 'Rahul', 'sales');
