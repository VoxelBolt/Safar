begin;

-- Convert outstanding registration requests into ordinary driver profiles.
-- This touches only rows in driver_applications; existing drivers are left alone.
do $migration$
declare
    v_application record;
    v_user_role public.user_role;
    v_driver public.drivers;
    v_vehicle public.vehicles;
    v_assigned_user uuid;
begin
    for v_application in
        select a.*
        from public.driver_applications as a
        order by a.created_at, a.user_id
        for update
    loop
        perform pg_catalog.pg_advisory_xact_lock(
            pg_catalog.hashtextextended(v_application.user_id::text, 1)
        );
        perform pg_catalog.pg_advisory_xact_lock(
            pg_catalog.hashtextextended(pg_catalog.lower(v_application.vehicle_identifier), 2)
        );

        select u.role into v_user_role
        from public.users as u
        where u.id = v_application.user_id
        for update;

        if not found or v_user_role <> 'DRIVER' then
            raise exception 'Pending driver account has an invalid role';
        end if;

        select d.* into v_driver
        from public.drivers as d
        where d.user_id = v_application.user_id
        for update;

        if found then
            select v.* into v_vehicle
            from public.vehicles as v
            where v.id = v_driver.vehicle_id
            for update;
            if not found or pg_catalog.lower(v_vehicle.identifier) <> pg_catalog.lower(v_application.vehicle_identifier) then
                raise exception 'Pending driver vehicle does not match its profile';
            end if;
        else
            select v.* into v_vehicle
            from public.vehicles as v
            where pg_catalog.lower(v.identifier) = pg_catalog.lower(v_application.vehicle_identifier)
            order by v.created_at, v.id
            limit 1
            for update;

            if not found then
                insert into public.vehicles(identifier, route_id, active)
                values (v_application.vehicle_identifier, v_application.route_id, false)
                on conflict (identifier) do nothing;

                select v.* into v_vehicle
                from public.vehicles as v
                where pg_catalog.lower(v.identifier) = pg_catalog.lower(v_application.vehicle_identifier)
                order by v.created_at, v.id
                limit 1
                for update;
            end if;

            if not found then
                raise exception 'Pending driver vehicle could not be registered';
            end if;
        end if;

        select d.user_id into v_assigned_user
        from public.drivers as d
        where d.vehicle_id = v_vehicle.id
        for update;

        if found and v_assigned_user <> v_application.user_id then
            raise exception 'Pending driver vehicle is already assigned to another driver';
        end if;

        update public.vehicles
        set route_id = v_application.route_id,
            active = case when v_driver.user_id is null then false else active end,
            updated_at = pg_catalog.now()
        where id = v_vehicle.id;

        if v_driver.user_id is null then
            insert into public.drivers(user_id, vehicle_id, route_id, verified)
            values (v_application.user_id, v_vehicle.id, v_application.route_id, true);
        else
            update public.drivers
            set route_id = v_application.route_id,
                verified = true,
                updated_at = pg_catalog.now()
            where user_id = v_application.user_id;
        end if;

        delete from public.driver_applications as a
        where a.user_id = v_application.user_id;
    end loop;
end;
$migration$;

-- The Android client still expects this response shape, so existing installed
-- builds remain compatible while the RPC now creates an immediately usable driver.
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
    v_identifier text := pg_catalog.btrim(p_vehicle_identifier);
    v_existing_driver public.drivers;
    v_vehicle public.vehicles;
    v_application public.driver_applications;
    v_user_role public.user_role;
    v_route_id uuid;
    v_assigned_user uuid;
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if v_name is null or v_name = '' then raise exception 'Name is required'; end if;
    if v_phone is null or v_phone = '' then raise exception 'Phone is required'; end if;
    if v_identifier is null or v_identifier = '' then raise exception 'Vehicle identifier is required'; end if;
    if not exists (select 1 from public.routes as r where r.id = p_route_id) then
        raise exception 'Route not found';
    end if;

    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_uid::text, 1));
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(pg_catalog.lower(v_identifier), 2));

    select u.role into v_user_role
    from public.users as u
    where u.id = v_uid
    for update;
    if found and v_user_role <> 'DRIVER' then
        raise exception 'User role is already PASSENGER';
    end if;

    select d.* into v_existing_driver
    from public.drivers as d
    where d.user_id = v_uid
    for update;

    if found then
        select v.* into v_vehicle
        from public.vehicles as v
        where v.id = v_existing_driver.vehicle_id
        for update;
        if not found then raise exception 'Driver vehicle could not be found'; end if;
        if pg_catalog.lower(v_vehicle.identifier) <> pg_catalog.lower(v_identifier)
           or (v_existing_driver.route_id is not null and v_existing_driver.route_id is distinct from p_route_id) then
            raise exception 'Driver profile already exists with different vehicle or route';
        end if;

        update public.users as u
        set name = v_name, phone = v_phone, updated_at = pg_catalog.now()
        where u.id = v_uid;
        v_route_id := coalesce(v_existing_driver.route_id, p_route_id);
        update public.vehicles as v
        set route_id = v_route_id, updated_at = pg_catalog.now()
        where v.id = v_vehicle.id;
        update public.drivers as d
        set route_id = v_route_id, verified = true, updated_at = pg_catalog.now()
        where d.user_id = v_uid;
        delete from public.driver_applications as a where a.user_id = v_uid;

        return query select v_uid, v_route_id, v_vehicle.identifier, 'APPROVED'::text;
        return;
    end if;

    select a.* into v_application
    from public.driver_applications as a
    where a.user_id = v_uid
    for update;
    if found and (pg_catalog.lower(v_application.vehicle_identifier) <> pg_catalog.lower(v_identifier)
                  or v_application.route_id is distinct from p_route_id) then
        raise exception 'Driver application already exists with different vehicle or route';
    end if;

    insert into public.users(id, name, phone, role)
    values (v_uid, v_name, v_phone, 'DRIVER')
    on conflict (id) do update
      set name = excluded.name, phone = excluded.phone, updated_at = pg_catalog.now();

    select v.* into v_vehicle
    from public.vehicles as v
    where pg_catalog.lower(v.identifier) = pg_catalog.lower(v_identifier)
    order by v.created_at, v.id
    limit 1
    for update;

    if not found then
        insert into public.vehicles(identifier, route_id, active)
        values (v_identifier, p_route_id, false)
        on conflict (identifier) do nothing;

        select v.* into v_vehicle
        from public.vehicles as v
        where pg_catalog.lower(v.identifier) = pg_catalog.lower(v_identifier)
        order by v.created_at, v.id
        limit 1
        for update;
    end if;

    if not found then raise exception 'Vehicle could not be registered'; end if;

    select d.user_id into v_assigned_user
    from public.drivers as d
    where d.vehicle_id = v_vehicle.id
    for update;
    if found and v_assigned_user <> v_uid then
        raise exception 'Vehicle is already assigned to another driver';
    end if;

    update public.vehicles as v
    set route_id = p_route_id, active = false, updated_at = pg_catalog.now()
    where v.id = v_vehicle.id;

    insert into public.drivers(user_id, vehicle_id, route_id, verified)
    values (v_uid, v_vehicle.id, p_route_id, true)
    on conflict on constraint drivers_pkey do update
      set vehicle_id = excluded.vehicle_id,
          route_id = excluded.route_id,
          verified = true,
          updated_at = pg_catalog.now();

    delete from public.driver_applications as a where a.user_id = v_uid;
    return query select v_uid, p_route_id, v_vehicle.identifier, 'APPROVED'::text;
end;
$function$;

revoke all on function public.register_driver(text, text, text, uuid) from public, anon;
grant execute on function public.register_driver(text, text, text, uuid) to authenticated;

commit;
