begin;
do $migration$
declare v_definition text;
begin
    v_definition := pg_catalog.pg_get_functiondef('public.start_work_session()'::regprocedure);
    v_definition := pg_catalog.replace(v_definition,
$find$    if not found or not v_driver.verified then
        raise exception 'Verified driver profile is required';
    end if;$find$,
$replace$    if not found then
        raise exception 'Driver profile is required';
    end if;$replace$);
    execute v_definition;

    v_definition := pg_catalog.pg_get_functiondef(
        'public.submit_vehicle_location(double precision,double precision,timestamp with time zone,double precision)'::regprocedure
    );
    v_definition := pg_catalog.replace(v_definition,
$find$    if not v_driver.verified then raise exception 'Driver is not verified'; end if;$find$,
$replace$    -- No manual approval is required for MVP drivers.$replace$);
    execute v_definition;

    v_definition := pg_catalog.pg_get_functiondef('public.register_passenger(text,text)'::regprocedure);
    v_definition := pg_catalog.replace(v_definition,
$find$    if found and v_user.role <> 'PASSENGER' then
        raise exception 'User role is already DRIVER';
    end if;$find$,
$replace$    if found then
        if v_user.role <> 'PASSENGER' then raise exception 'Account role does not match passenger registration'; end if;
        if pg_catalog.lower(pg_catalog.btrim(v_user.name)) is distinct from pg_catalog.lower(pg_catalog.btrim(p_name)) then
            raise exception 'Name does not match';
        end if;
        if v_user.phone is distinct from pg_catalog.btrim(p_phone) then raise exception 'Phone does not match'; end if;
        return v_user;
    end if;$replace$);
    execute v_definition;

    v_definition := pg_catalog.pg_get_functiondef('public.register_driver(text,text,text,uuid)'::regprocedure);
    v_definition := pg_catalog.replace(v_definition,
$find$        if pg_catalog.lower(v_vehicle.identifier) <> pg_catalog.lower(v_identifier)
           or (v_existing_driver.route_id is not null and v_existing_driver.route_id is distinct from p_route_id) then
            raise exception 'Driver profile already exists with different vehicle or route';
        end if;$find$,
$replace$        if not exists (select 1 from public.users u where u.id=v_uid and pg_catalog.lower(pg_catalog.btrim(u.name))=pg_catalog.lower(v_name)) then
            raise exception 'Name does not match';
        end if;
        if not exists (select 1 from public.users u where u.id=v_uid and u.phone=v_phone) then
            raise exception 'Phone does not match';
        end if;
        if pg_catalog.lower(v_vehicle.identifier) <> pg_catalog.lower(v_identifier) then raise exception 'Vehicle number does not match'; end if;
        if v_existing_driver.route_id is not null and v_existing_driver.route_id is distinct from p_route_id then
            raise exception 'Route does not match';
        end if;$replace$);
    execute v_definition;
end;
$migration$;
commit;
