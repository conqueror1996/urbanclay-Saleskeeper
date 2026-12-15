-- Update 09: "Note is right / Something's wrong" on each call note (teaches the AI where it goes wrong).
alter table public.call_cards add column if not exists feedback text check (feedback in ('right', 'wrong'));
alter table public.call_cards add column if not exists feedback_note text;
alter table public.call_cards add column if not exists feedback_at timestamptz;
select count(*) as cards from public.call_cards;
