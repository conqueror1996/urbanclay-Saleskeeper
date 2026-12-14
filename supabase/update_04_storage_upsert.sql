-- Update 04 (applied 14 Dec 2026): phones upload with "x-upsert: true", which needs
-- read + update rights as well as insert. Each person can only touch their own folder.
create policy inbox_read_own on storage.objects for select to authenticated
  using (bucket_id = 'inbox' and (storage.foldername(name))[1] = auth.uid()::text);
create policy inbox_update_own on storage.objects for update to authenticated
  using (bucket_id = 'inbox' and (storage.foldername(name))[1] = auth.uid()::text)
  with check (bucket_id = 'inbox' and (storage.foldername(name))[1] = auth.uid()::text);
