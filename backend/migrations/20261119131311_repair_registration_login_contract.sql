-- Registration must create new profiles only. Existing profiles use their
-- dedicated login RPCs and keep their stored route and identity unchanged.

create or replace function public.register_passenger(p_name text, p_phone text)
returns public.users
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
    v_name text := pg_catalog.btrim(coalesce(p_name, ''));
    v_phone text := pg_catalog.btrim(coalesce(p_phone, ''));
    v_phone_key text := pg_catalog.regexp_replace(pg_catalog.btrim(coalesce(p_phone, '')), '[^0-9]', '', 'g');
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if not exists (select 1 from auth.users as a where a.id = v_uid) then
        raise exception 'Authenticated user does not exist';
    end if;
    if v_name = '' then raise exception 'Name is required'; end if;
    if v_phone_key = '' then raise exception 'Phone is required'; end if;

    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_phone_key, 1));

    if exists (
        select 1 from public.users as u
        where pg_catalog.regexp_replace(pg_catalog.btrim(u.phone), '[^0-9]', '', 'g') = v_phone_key
    ) then
        raise exception 'SAFAR_PHONE_TAKEN';
    end if;
    if exists (select 1 from public.users as u where u.id = v_uid) then
        raise exception 'SAFAR_SESSION_HAS_PROFILE';
    end if;

    insert into public.users(id, name, phone, role)
    values (v_uid, v_name, v_phone, 'PASSENGER');
    return (select u from public.users as u where u.id = v_uid);
end;
$function$;

revoke all on function public.register_passenger(text, text) from public, anon;
grant execute on function public.register_passenger(text, text) to authenticated;

create or replace function public.register_driver(
    p_name text,
    p_phone text,
    p_vehicle_identifier text,
    p_route_id uuid
)
returns table (user_id uuid, route_id uuid, vehicle_identifier text, status text)
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
    v_name text := pg_catalog.btrim(coalesce(p_name, ''));
    v_phone text := pg_catalog.btrim(coalesce(p_phone, ''));
    v_phone_key text := pg_catalog.regexp_replace(pg_catalog.btrim(coalesce(p_phone, '')), '[^0-9]', '', 'g');
    v_identifier text := pg_catalog.btrim(coalesce(p_vehicle_identifier, ''));
    v_vehicle_key text := pg_catalog.upper(pg_catalog.regexp_replace(pg_catalog.btrim(coalesce(p_vehicle_identifier, '')), '[\s-]', '', 'g'));
    v_vehicle public.vehicles;
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if not exists (select 1 from auth.users as a where a.id = v_uid) then
        raise exception 'Authenticated user does not exist';
    end if;
    if v_name = '' then raise exception 'Name is required'; end if;
    if v_phone_key = '' then raise exception 'Phone is required'; end if;
    if v_vehicle_key = '' then raise exception 'Vehicle identifier is required'; end if;
    if p_route_id is null or not exists (select 1 from public.routes as r where r.id = p_route_id) then
        raise exception 'Route not found';
    end if;

    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_phone_key, 1));
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_vehicle_key, 2));

    if exists (
        select 1 from public.users as u
        where pg_catalog.regexp_replace(pg_catalog.btrim(u.phone), '[^0-9]', '', 'g') = v_phone_key
    ) then
        raise exception 'SAFAR_PHONE_TAKEN';
    end if;
    if exists (
        select 1 from public.drivers as d
        join public.vehicles as v on v.id = d.vehicle_id
        where pg_catalog.upper(pg_catalog.regexp_replace(pg_catalog.btrim(v.identifier), '[\s-]', '', 'g')) = v_vehicle_key
    ) or exists (
        select 1 from public.driver_applications as a
        where pg_catalog.upper(pg_catalog.regexp_replace(pg_catalog.btrim(a.vehicle_identifier), '[\s-]', '', 'g')) = v_vehicle_key
    ) then
        raise exception 'SAFAR_VEHICLE_TAKEN';
    end if;
    if exists (select 1 from public.users as u where u.id = v_uid) then
        raise exception 'SAFAR_SESSION_HAS_PROFILE';
    end if;

    insert into public.users(id, name, phone, role)
    values (v_uid, v_name, v_phone, 'DRIVER');

    -- An unassigned vehicle row may be reused; assigned numbers were rejected above.
    select v.* into v_vehicle
    from public.vehicles as v
    where pg_catalog.upper(pg_catalog.regexp_replace(pg_catalog.btrim(v.identifier), '[\s-]', '', 'g')) = v_vehicle_key
    order by v.created_at, v.id
    limit 1
    for update;

    if not found then
        insert into public.vehicles(identifier, route_id, active)
        values (v_identifier, p_route_id, false)
        on conflict (identifier) do nothing;
        select v.* into v_vehicle
        from public.vehicles as v
        where pg_catalog.upper(pg_catalog.regexp_replace(pg_catalog.btrim(v.identifier), '[\s-]', '', 'g')) = v_vehicle_key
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

revoke all on function public.register_driver(text, text, text, uuid) from public, anon;
grant execute on function public.register_driver(text, text, text, uuid) to authenticated;

create or replace function public.login_passenger(p_name text, p_phone text)
returns public.users
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
    v_name_key text := pg_catalog.lower(pg_catalog.regexp_replace(pg_catalog.btrim(coalesce(p_name, '')), '\s+', ' ', 'g'));
    v_phone_key text := pg_catalog.regexp_replace(pg_catalog.btrim(coalesce(p_phone, '')), '[^0-9]', '', 'g');
    v_user public.users;
    v_current_user public.users;
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if v_name_key = '' then raise exception 'Name is required'; end if;
    if v_phone_key = '' then raise exception 'Phone is required'; end if;

    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_phone_key, 1));
    select u.* into v_user from public.users as u
    where pg_catalog.regexp_replace(pg_catalog.btrim(u.phone), '[^0-9]', '', 'g') = v_phone_key
    for update;

    if not found then
        if exists (
            select 1 from public.users as u
            where u.role = 'PASSENGER'
              and pg_catalog.lower(pg_catalog.regexp_replace(pg_catalog.btrim(u.name), '\s+', ' ', 'g')) = v_name_key
        ) then
            raise exception 'SAFAR_LOGIN_MISMATCH:phone';
        end if;
        raise exception 'SAFAR_LOGIN_NOT_FOUND';
    end if;
    if v_user.role <> 'PASSENGER' then raise exception 'SAFAR_LOGIN_ROLE_MISMATCH'; end if;
    if pg_catalog.lower(pg_catalog.regexp_replace(pg_catalog.btrim(v_user.name), '\s+', ' ', 'g')) <> v_name_key then
        raise exception 'SAFAR_LOGIN_MISMATCH:name';
    end if;

    if v_user.id <> v_uid then
        select u.* into v_current_user from public.users as u where u.id = v_uid for update;
        if found then
            raise exception 'SAFAR_SESSION_HAS_PROFILE';
        end if;
        update public.users as u set id = v_uid, updated_at = pg_catalog.now()
        where u.id = v_user.id returning u.* into v_user;
    end if;
    return v_user;
end;
$function$;

revoke all on function public.login_passenger(text, text) from public, anon;
grant execute on function public.login_passenger(text, text) to authenticated;

create or replace function public.login_driver_by_identifiers(p_phone text, p_vehicle_identifier text)
returns public.users
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_uid uuid := auth.uid();
    v_phone_key text := pg_catalog.regexp_replace(pg_catalog.btrim(coalesce(p_phone, '')), '[^0-9]', '', 'g');
    v_vehicle_key text := pg_catalog.upper(pg_catalog.regexp_replace(pg_catalog.btrim(coalesce(p_vehicle_identifier, '')), '[\s-]', '', 'g'));
    v_user public.users;
    v_current_user public.users;
    v_vehicle_owner uuid;
    v_driver_vehicle text;
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if v_phone_key = '' then raise exception 'Phone is required'; end if;
    if v_vehicle_key = '' then raise exception 'Vehicle identifier is required'; end if;

    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_phone_key, 1));
    select u.* into v_user from public.users as u
    where pg_catalog.regexp_replace(pg_catalog.btrim(u.phone), '[^0-9]', '', 'g') = v_phone_key
    for update;

    if not found then
        select d.user_id into v_vehicle_owner
        from public.drivers as d join public.vehicles as v on v.id = d.vehicle_id
        where pg_catalog.upper(pg_catalog.regexp_replace(pg_catalog.btrim(v.identifier), '[\s-]', '', 'g')) = v_vehicle_key;
        if v_vehicle_owner is not null then raise exception 'SAFAR_LOGIN_MISMATCH:phone'; end if;
        raise exception 'SAFAR_LOGIN_NOT_FOUND';
    end if;
    if v_user.role <> 'DRIVER' then raise exception 'SAFAR_LOGIN_ROLE_MISMATCH'; end if;

    select v.identifier into v_driver_vehicle
    from public.drivers as d join public.vehicles as v on v.id = d.vehicle_id
    where d.user_id = v_user.id;
    if v_driver_vehicle is null then
        select a.vehicle_identifier into v_driver_vehicle
        from public.driver_applications as a where a.user_id = v_user.id;
    end if;
    if v_driver_vehicle is null or
       pg_catalog.upper(pg_catalog.regexp_replace(pg_catalog.btrim(v_driver_vehicle), '[\s-]', '', 'g')) <> v_vehicle_key then
        raise exception 'SAFAR_LOGIN_MISMATCH:vehicle';
    end if;

    if v_user.id <> v_uid then
        select u.* into v_current_user from public.users as u where u.id = v_uid for update;
        if found then
            raise exception 'SAFAR_SESSION_HAS_PROFILE';
        end if;
        update public.users as u set id = v_uid, updated_at = pg_catalog.now()
        where u.id = v_user.id returning u.* into v_user;
    end if;
    update public.drivers as d set verified = true, updated_at = pg_catalog.now()
    where d.user_id = v_uid and not d.verified;
    return v_user;
end;
$function$;

revoke all on function public.login_driver_by_identifiers(text, text) from public, anon;
grant execute on function public.login_driver_by_identifiers(text, text) to authenticated;
