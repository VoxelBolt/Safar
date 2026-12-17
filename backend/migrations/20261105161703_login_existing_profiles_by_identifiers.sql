begin;

-- Anonymous Auth IDs are device-local. When a user supplies an exact existing
-- identity on another device, move the profile and its dependent rows to the
-- current anonymous Auth ID so normal RLS checks continue to use auth.uid().
alter table public.drivers
    drop constraint if exists drivers_user_id_fkey,
    add constraint drivers_user_id_fkey
        foreign key (user_id) references public.users(id)
        on update cascade on delete cascade;

alter table public.favorite_vehicles
    drop constraint if exists favorite_vehicles_user_id_fkey,
    add constraint favorite_vehicles_user_id_fkey
        foreign key (user_id) references public.users(id)
        on update cascade on delete cascade;

alter table public.passenger_current_state
    drop constraint if exists passenger_current_state_passenger_id_fkey,
    add constraint passenger_current_state_passenger_id_fkey
        foreign key (passenger_id) references public.users(id)
        on update cascade on delete cascade;

alter table public.driver_applications
    drop constraint if exists driver_applications_user_id_fkey,
    add constraint driver_applications_user_id_fkey
        foreign key (user_id) references public.users(id)
        on update cascade on delete cascade;

alter table public.work_sessions
    drop constraint if exists work_sessions_driver_id_fkey,
    add constraint work_sessions_driver_id_fkey
        foreign key (driver_id) references public.drivers(user_id)
        on update cascade on delete cascade;

create or replace function public.register_passenger(p_name text, p_phone text)
returns public.users
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
    v_name text := pg_catalog.btrim(p_name);
    v_phone text := pg_catalog.btrim(p_phone);
    v_phone_key text := pg_catalog.regexp_replace(pg_catalog.btrim(p_phone), '[^0-9]', '', 'g');
    v_user public.users;
    v_current_user public.users;
    v_phone_matches integer;
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if v_name is null or v_name = '' then raise exception 'Name is required'; end if;
    if v_phone is null or v_phone = '' then raise exception 'Phone is required'; end if;
    if not exists (select 1 from auth.users as a where a.id = v_uid) then
        raise exception 'Authenticated user does not exist';
    end if;

    if v_phone_key = '' then raise exception 'Phone is required'; end if;
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_phone_key, 1));

    select pg_catalog.count(*)::integer into v_phone_matches
    from public.users as u
    where pg_catalog.regexp_replace(pg_catalog.btrim(u.phone), '[^0-9]', '', 'g') = v_phone_key;
    if v_phone_matches > 1 then
        raise exception 'Phone matches multiple profiles';
    end if;

    select u.* into v_user
    from public.users as u
    where pg_catalog.regexp_replace(pg_catalog.btrim(u.phone), '[^0-9]', '', 'g') = v_phone_key
    for update;

    if found then
        if pg_catalog.lower(pg_catalog.btrim(v_user.name)) <> pg_catalog.lower(v_name) then
            raise exception 'Name does not match';
        end if;
        if v_user.role <> 'PASSENGER' then
            raise exception 'Phone number does not match';
        end if;

        if v_user.id <> v_uid then
            select u.* into v_current_user
            from public.users as u
            where u.id = v_uid
            for update;
            if found then
                raise exception 'Current session already belongs to another profile';
            end if;

            update public.users as u
            set id = v_uid, updated_at = pg_catalog.now()
            where u.id = v_user.id
            returning u.* into v_user;
        end if;
        return v_user;
    end if;

    select u.* into v_current_user
    from public.users as u
    where u.id = v_uid
    for update;
    if found then
        if v_current_user.role <> 'PASSENGER' then
            raise exception 'Account role does not match passenger registration';
        end if;
        raise exception 'Phone does not match';
    end if;

    insert into public.users(id, name, phone, role)
    values (v_uid, v_name, v_phone, 'PASSENGER')
    returning * into v_user;
    return v_user;
end;
$function$;

create or replace function public.register_driver(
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
    v_phone_key text := pg_catalog.regexp_replace(pg_catalog.btrim(p_phone), '[^0-9]', '', 'g');
    v_identifier text := pg_catalog.btrim(p_vehicle_identifier);
    v_phone_user public.users;
    v_current_user public.users;
    v_existing_driver public.drivers;
    v_vehicle public.vehicles;
    v_application public.driver_applications;
    v_match_count integer;
    v_has_driver boolean := false;
    v_has_application boolean := false;
    v_verified boolean := false;
    v_existing_route_id uuid;
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if v_name is null or v_name = '' then raise exception 'Name is required'; end if;
    if v_phone is null or v_phone = '' then raise exception 'Phone is required'; end if;
    if v_identifier is null or v_identifier = '' then raise exception 'Vehicle identifier is required'; end if;
    if not exists (select 1 from auth.users as a where a.id = v_uid) then
        raise exception 'Authenticated user does not exist';
    end if;
    if not exists (select 1 from public.routes as r where r.id = p_route_id) then
        raise exception 'Route not found';
    end if;

    -- Lock identity keys in a stable order so two simultaneous registrations
    -- cannot create conflicting phone or vehicle profiles.
    if v_phone_key = '' then raise exception 'Phone is required'; end if;
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_phone_key, 1));
    perform pg_catalog.pg_advisory_xact_lock(
        pg_catalog.hashtextextended(pg_catalog.lower(v_identifier), 2)
    );

    select pg_catalog.count(*)::integer into v_match_count
    from public.users as u
    where pg_catalog.regexp_replace(pg_catalog.btrim(u.phone), '[^0-9]', '', 'g') = v_phone_key;
    if v_match_count > 1 then
        raise exception 'Phone matches multiple profiles';
    end if;

    select u.* into v_phone_user
    from public.users as u
    where pg_catalog.regexp_replace(pg_catalog.btrim(u.phone), '[^0-9]', '', 'g') = v_phone_key
    for update;

    if found then
        if v_phone_user.role <> 'DRIVER' then
            raise exception 'Phone number does not match';
        end if;
        if pg_catalog.lower(pg_catalog.btrim(v_phone_user.name)) <> pg_catalog.lower(v_name) then
            raise exception 'Name does not match';
        end if;

        select d.* into v_existing_driver
        from public.drivers as d
        where d.user_id = v_phone_user.id
        for update;
        v_has_driver := found;

        if v_has_driver then
            select v.* into v_vehicle
            from public.vehicles as v
            where v.id = v_existing_driver.vehicle_id
            for update;
            if not found then raise exception 'Driver vehicle could not be found'; end if;
            if pg_catalog.lower(pg_catalog.btrim(v_vehicle.identifier)) <> pg_catalog.lower(v_identifier) then
                raise exception 'Vehicle number does not match';
            end if;
            v_verified := v_existing_driver.verified;
            v_existing_route_id := coalesce(v_existing_driver.route_id, v_vehicle.route_id);
        else
            select a.* into v_application
            from public.driver_applications as a
            where a.user_id = v_phone_user.id
            for update;
            v_has_application := found;
            if not v_has_application then
                raise exception 'Vehicle number does not match';
            end if;
            if pg_catalog.lower(pg_catalog.btrim(v_application.vehicle_identifier)) <> pg_catalog.lower(v_identifier) then
                raise exception 'Vehicle number does not match';
            end if;
            v_existing_route_id := v_application.route_id;
        end if;

        -- Name and the newly selected route do not identify an existing driver.
        -- Rebind the profile to this device's anonymous Auth ID and keep its
        -- stored name, vehicle, route, work history, and favorites.
        if v_phone_user.id <> v_uid then
            select u.* into v_current_user
            from public.users as u
            where u.id = v_uid
            for update;
            if found then
                raise exception 'Current session already belongs to another profile';
            end if;

            update public.users as u
            set id = v_uid, updated_at = pg_catalog.now()
            where u.id = v_phone_user.id;
        end if;

        if v_has_driver then
            return query
            select v_uid, coalesce(v_existing_route_id, p_route_id), v_vehicle.identifier,
                   case when v_verified then 'APPROVED' else 'PENDING' end;
        else
            return query
            select v_uid, coalesce(v_existing_route_id, p_route_id), v_application.vehicle_identifier,
                   'PENDING'::text;
        end if;
        return;
    end if;

    -- No phone matched. If the vehicle belongs to an existing account, report
    -- the other identity field that failed instead of a generic registration error.
    select pg_catalog.count(*)::integer into v_match_count
    from public.drivers as d
    join public.vehicles as v on v.id = d.vehicle_id
    where pg_catalog.lower(pg_catalog.btrim(v.identifier)) = pg_catalog.lower(v_identifier);
    if v_match_count > 1 then
        raise exception 'Vehicle matches multiple profiles';
    elsif v_match_count = 1 then
        raise exception 'Phone number does not match';
    end if;

    select pg_catalog.count(*)::integer into v_match_count
    from public.driver_applications as a
    where pg_catalog.lower(pg_catalog.btrim(a.vehicle_identifier)) = pg_catalog.lower(v_identifier);
    if v_match_count > 1 then
        raise exception 'Vehicle matches multiple profiles';
    elsif v_match_count = 1 then
        raise exception 'Phone number does not match';
    end if;

    select u.* into v_current_user
    from public.users as u
    where u.id = v_uid
    for update;
    if found then
        if v_current_user.role <> 'DRIVER' then
            raise exception 'Phone number does not match';
        end if;
        raise exception 'Phone number does not match';
    end if;

    insert into public.users(id, name, phone, role)
    values (v_uid, v_name, v_phone, 'DRIVER');

    select v.* into v_vehicle
    from public.vehicles as v
    where pg_catalog.lower(pg_catalog.btrim(v.identifier)) = pg_catalog.lower(v_identifier)
    order by v.created_at, v.id
    limit 1
    for update;

    if not found then
        insert into public.vehicles(identifier, route_id, active)
        values (v_identifier, p_route_id, false)
        on conflict (identifier) do nothing;

        select v.* into v_vehicle
        from public.vehicles as v
        where pg_catalog.lower(pg_catalog.btrim(v.identifier)) = pg_catalog.lower(v_identifier)
        order by v.created_at, v.id
        limit 1
        for update;
    end if;

    if not found then raise exception 'Vehicle could not be registered'; end if;

    update public.vehicles as v
    set route_id = p_route_id, active = false, updated_at = pg_catalog.now()
    where v.id = v_vehicle.id;

    insert into public.drivers(user_id, vehicle_id, route_id, verified)
    values (v_uid, v_vehicle.id, p_route_id, true);
    delete from public.driver_applications as a where a.user_id = v_uid;

    return query select v_uid, p_route_id, v_vehicle.identifier, 'APPROVED'::text;
end;
$function$;

revoke all on function public.register_passenger(text, text) from public, anon;
grant execute on function public.register_passenger(text, text) to authenticated;
revoke all on function public.register_driver(text, text, text, uuid) from public, anon;
grant execute on function public.register_driver(text, text, text, uuid) to authenticated;

-- Treat formatting variants of the same phone number as one identity across
-- both roles, while keeping the human-entered value for display.
drop index if exists public.users_phone_unique;
create unique index users_phone_unique
    on public.users (pg_catalog.regexp_replace(phone, '[^0-9]', '', 'g'));

commit;
