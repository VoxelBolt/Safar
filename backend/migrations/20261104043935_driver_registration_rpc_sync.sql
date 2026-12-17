begin;

-- Keep pending applications separate from the fleet's assigned vehicles.
-- Existing verified driver rows are intentionally left untouched.
create table if not exists public.driver_applications (
    user_id uuid primary key references public.users(id) on delete cascade,
    vehicle_identifier text not null
        check (length(pg_catalog.btrim(vehicle_identifier)) > 0),
    route_id uuid not null references public.routes(id) on delete restrict,
    created_at timestamptz not null default pg_catalog.now(),
    updated_at timestamptz not null default pg_catalog.now()
);

alter table public.driver_applications enable row level security;
revoke all on table public.driver_applications from public, anon, authenticated;

-- Replace the deployed three-argument RPC with the route-aware API used by the
-- current Android client. The function only creates a pending application; it
-- does not reserve a vehicle or approve a new driver.
drop function if exists public.register_driver(text, text, text);
drop function if exists public.register_driver(text, text, text, uuid);

create function public.register_driver(
    p_name text,
    p_phone text,
    p_vehicle_identifier text,
    p_route_id uuid
)
returns table (
    user_id uuid,
    route_id uuid,
    vehicle_identifier text,
    status text
)
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
    v_name text := pg_catalog.btrim(p_name);
    v_phone text := pg_catalog.btrim(p_phone);
    v_identifier text := pg_catalog.btrim(p_vehicle_identifier);
    v_existing_driver public.drivers;
    v_vehicle public.vehicles;
    v_application public.driver_applications;
    v_user_role public.user_role;
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if v_name is null or v_name = '' then raise exception 'Name is required'; end if;
    if v_phone is null or v_phone = '' then raise exception 'Phone is required'; end if;
    if v_identifier is null or v_identifier = '' then raise exception 'Vehicle identifier is required'; end if;
    if not exists (select 1 from public.routes as r where r.id = p_route_id) then
        raise exception 'Route not found';
    end if;

    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_uid::text, 1));
    select u.role into v_user_role from public.users as u where u.id = v_uid for update;
    if found and v_user_role <> 'DRIVER' then
        raise exception 'User role is already PASSENGER';
    end if;

    select d.* into v_existing_driver
    from public.drivers as d
    where d.user_id = v_uid
    for update;
    if found then
        select v.* into v_vehicle from public.vehicles as v where v.id = v_existing_driver.vehicle_id;
        if pg_catalog.lower(v_vehicle.identifier) <> pg_catalog.lower(v_identifier)
           or (v_existing_driver.route_id is not null
               and v_existing_driver.route_id is distinct from p_route_id) then
            raise exception 'Driver profile already exists with different vehicle or route';
        end if;
        update public.users as u
        set name = v_name, phone = v_phone, updated_at = pg_catalog.now()
        where u.id = v_uid;
        if not v_existing_driver.verified then
            insert into public.driver_applications(user_id, vehicle_identifier, route_id)
            values (v_uid, v_vehicle.identifier, p_route_id)
            on conflict (user_id) do nothing;
            select a.* into v_application
            from public.driver_applications as a
            where a.user_id = v_uid;
            if pg_catalog.lower(v_application.vehicle_identifier) <> pg_catalog.lower(v_identifier)
               or v_application.route_id is distinct from p_route_id then
                raise exception 'Driver application already exists with different vehicle or route';
            end if;
        end if;
        return query
        select v_uid, coalesce(v_existing_driver.route_id, p_route_id), v_vehicle.identifier,
               case when v_existing_driver.verified then 'APPROVED' else 'PENDING' end;
        return;
    end if;

    select a.* into v_application
    from public.driver_applications as a
    where a.user_id = v_uid
    for update;
    if found then
        if pg_catalog.lower(v_application.vehicle_identifier) <> pg_catalog.lower(v_identifier)
           or v_application.route_id is distinct from p_route_id then
            raise exception 'Driver application already exists with different vehicle or route';
        end if;
        update public.users as u
        set name = v_name, phone = v_phone, updated_at = pg_catalog.now()
        where u.id = v_uid;
        return query select v_uid, v_application.route_id, v_application.vehicle_identifier, 'PENDING';
        return;
    end if;

    insert into public.users(id, name, phone, role)
    values (v_uid, v_name, v_phone, 'DRIVER')
    on conflict (id) do update
      set name = excluded.name, phone = excluded.phone, updated_at = pg_catalog.now();

    insert into public.driver_applications(user_id, vehicle_identifier, route_id)
    values (v_uid, v_identifier, p_route_id);

    return query select v_uid, p_route_id, v_identifier, 'PENDING';
end;
$function$;

revoke all on function public.register_driver(text, text, text, uuid) from public, anon;
grant execute on function public.register_driver(text, text, text, uuid) to authenticated;

create or replace function public.get_driver_application()
returns table (
    user_id uuid,
    route_id uuid,
    vehicle_identifier text,
    status text
)
language sql
stable
security definer
set search_path = ''
as $function$
    select a.user_id, a.route_id, a.vehicle_identifier, 'PENDING'::text
    from public.driver_applications as a
    where a.user_id = (select auth.uid())
$function$;

revoke all on function public.get_driver_application() from public, anon;
grant execute on function public.get_driver_application() to authenticated;

commit;
