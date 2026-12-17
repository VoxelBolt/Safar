begin;

-- Keep a server-side heartbeat separate from the device fix timestamp. The
-- former keeps presence current; the latter rejects out-of-order GPS fixes.
alter table public.passenger_current_state
    add column if not exists location_fix_at timestamptz,
    add column if not exists is_active boolean not null default true;

update public.passenger_current_state
set location_fix_at = recorded_at
where location_fix_at is null;

alter table public.passenger_current_state
    alter column location_fix_at set not null;

create index if not exists passenger_current_state_route_updated_idx
    on public.passenger_current_state (route_id, is_active, updated_at desc);

-- Passenger GPS rows are accessed through route-scoped RPCs only.
alter table public.passenger_current_state enable row level security;
-- Keep the pre-existing permissive policy from exposing exact passenger GPS
-- coordinates through direct table reads. The definer RPCs below bypass RLS.
create policy passenger_current_state_deny_direct_read
on public.passenger_current_state as restrictive
for select to authenticated
using (false);

create or replace function public.broadcast_passenger_location()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
begin
    if tg_op = 'UPDATE' and old.route_id is distinct from new.route_id then
        perform realtime.send(
            pg_catalog.jsonb_build_object('passenger_id', old.passenger_id, 'route_id', old.route_id),
            'passenger_location_removed',
            'safar:passenger-location:route:' || old.route_id::text,
            true
        );
    end if;

    if not new.is_active then
        perform realtime.send(
            pg_catalog.jsonb_build_object('passenger_id', new.passenger_id, 'route_id', new.route_id),
            'passenger_location_removed',
            'safar:passenger-location:route:' || new.route_id::text,
            true
        );
        return null;
    end if;

    perform realtime.send(
        pg_catalog.jsonb_build_object(
            'passenger_id', new.passenger_id,
            'route_id', new.route_id,
            'latitude', new.latitude,
            'longitude', new.longitude,
            'recorded_at', new.recorded_at
        ),
        'passenger_location',
        'safar:passenger-location:route:' || new.route_id::text,
        true
    );
    return null;
end;
$function$;
create trigger passenger_current_state_broadcast
after insert or update on public.passenger_current_state
for each row execute function public.broadcast_passenger_location();

create or replace function public.publish_passenger_location(
    p_route_id uuid,
    p_latitude double precision,
    p_longitude double precision,
    p_recorded_at timestamptz
)
returns void
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
    v_now timestamptz := pg_catalog.clock_timestamp();
begin
    if v_uid is null then
        raise exception 'Authentication is required';
    end if;
    if not exists (
        select 1 from public.users as u where u.id = v_uid and u.role = 'PASSENGER'
    ) then
        raise exception 'Registered passenger profile is required';
    end if;
    if not exists (select 1 from public.routes as r where r.id = p_route_id) then
        raise exception 'Route not found';
    end if;
    if p_latitude is null or p_longitude is null
       or p_latitude not between -90 and 90
       or p_longitude not between -180 and 180 then
        raise exception 'Invalid coordinates';
    end if;
    if p_recorded_at is null
       or p_recorded_at < v_now - interval '3 minutes'
       or p_recorded_at > v_now + interval '30 seconds' then
        raise exception 'Location fix is stale or device clock is out of sync';
    end if;

    insert into public.passenger_current_state(
        passenger_id, route_id, latitude, longitude, recorded_at, location_fix_at, updated_at, is_active
    ) values (v_uid, p_route_id, p_latitude, p_longitude, v_now, p_recorded_at, v_now, true)
    on conflict (passenger_id) do update set
        route_id = excluded.route_id,
        latitude = excluded.latitude,
        longitude = excluded.longitude,
        recorded_at = excluded.recorded_at,
        location_fix_at = excluded.location_fix_at,
        updated_at = excluded.updated_at,
        is_active = true
    where excluded.location_fix_at > public.passenger_current_state.location_fix_at;
end;
$function$;

create or replace function public.remove_passenger_location(p_route_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
begin
    if v_uid is null then
        raise exception 'Authentication is required';
    end if;
    if not exists (
        select 1 from public.users as u where u.id = v_uid and u.role = 'PASSENGER'
    ) then
        raise exception 'Registered passenger profile is required';
    end if;

    update public.passenger_current_state
    set is_active = false, updated_at = pg_catalog.clock_timestamp()
    where passenger_id = v_uid and route_id = p_route_id and is_active;
end;
$function$;

create or replace function public.get_active_passenger_locations(p_route_id uuid)
returns table (
    passenger_id uuid,
    route_id uuid,
    latitude double precision,
    longitude double precision,
    recorded_at timestamptz
)
language plpgsql
stable
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
begin
    if v_uid is null then
        raise exception 'Authentication is required';
    end if;
    if not exists (
        select 1
        from public.users as u
        join public.drivers as d on d.user_id = u.id
        where u.id = v_uid
          and u.role = 'DRIVER'
          and d.route_id = p_route_id
    ) then
        raise exception 'Driver assigned to this route is required';
    end if;

    return query
    select p.passenger_id, p.route_id, p.latitude, p.longitude, p.recorded_at
    from public.passenger_current_state as p
    join public.users as u on u.id = p.passenger_id and u.role = 'PASSENGER'
    where p.route_id = p_route_id
      and p.is_active
      and p.updated_at >= pg_catalog.now() - interval '1 minute'
    order by p.updated_at desc;
end;
$function$;

-- Recreate the app's route snapshot RPC. Drivers may read only their assigned
-- route; passengers may select any of the currently supported routes.
create or replace function public.get_vehicles_for_route(p_route_id uuid)
returns table (
    id uuid,
    identifier text,
    route_id uuid,
    active boolean,
    latitude double precision,
    longitude double precision,
    recorded_at timestamptz,
    heading_degrees double precision
)
language plpgsql
stable
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
    v_role public.user_role;
begin
    if v_uid is null then
        raise exception 'Authentication is required';
    end if;

    select u.role into v_role from public.users as u where u.id = v_uid;
    if not found then
        raise exception 'Registered profile is required';
    end if;
    if not exists (select 1 from public.routes as r where r.id = p_route_id) then
        raise exception 'Route not found';
    end if;

    if v_role = 'DRIVER' and not exists (
        select 1 from public.drivers as d
        where d.user_id = v_uid and d.route_id = p_route_id
    ) then
        raise exception 'Driver assigned to this route is required';
    elsif v_role not in ('DRIVER', 'PASSENGER') then
        raise exception 'Unsupported profile role';
    end if;

    return query
    select v.id, v.identifier, v.route_id, true,
           s.latitude, s.longitude, s.recorded_at, s.heading_degrees
    from public.vehicles as v
    join public.vehicle_current_state as s on s.vehicle_id = v.id
    where v.route_id = p_route_id
      and v.active
      and s.route_id = v.route_id
      and s.recorded_at >= pg_catalog.now() - interval '1 minute'
    order by s.recorded_at desc;
end;
$function$;

grant execute on function public.publish_passenger_location(uuid, double precision, double precision, timestamptz)
    to authenticated;
grant execute on function public.remove_passenger_location(uuid) to authenticated;
grant execute on function public.get_active_passenger_locations(uuid) to authenticated;
grant execute on function public.get_vehicles_for_route(uuid) to authenticated;

create policy safar_passenger_location_broadcast_read
on realtime.messages for select to authenticated
using (
    extension = 'broadcast'
    and exists (
        select 1
        from public.drivers as d
        join public.users as u on u.id = d.user_id
        where d.user_id = (select auth.uid())
          and u.role = 'DRIVER'
          and realtime.topic() = 'safar:passenger-location:route:' || d.route_id::text
    )
);

commit;
