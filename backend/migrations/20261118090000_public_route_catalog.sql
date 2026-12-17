-- Route numbers and their public geometry are needed before a user registers.
-- Allow the unauthenticated PostgREST role to read this catalogue without
-- requiring anonymous Auth sign-in. RLS remains enabled for all other data.
grant select on table public.routes to anon;

drop policy if exists routes_read_anon on public.routes;
create policy routes_read_anon
on public.routes for select
to anon
using (true);
