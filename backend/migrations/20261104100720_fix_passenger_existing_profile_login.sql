create or replace function public.register_passenger(p_name text, p_phone text)
returns public.users
language plpgsql
security definer
set search_path = public, pg_temp
as $function$
declare
    v_user public.users;
    v_uid uuid := auth.uid();
    v_name text := pg_catalog.btrim(p_name);
    v_phone text := pg_catalog.btrim(p_phone);
begin
    if v_uid is null then raise exception 'Authentication is required'; end if;
    if not exists (select 1 from auth.users where id = v_uid) then
        raise exception 'Authenticated user does not exist';
    end if;

    select * into v_user from public.users where id = v_uid for update;
    if found then
        if v_user.role <> 'PASSENGER' then raise exception 'Account role does not match passenger registration'; end if;
        if pg_catalog.lower(v_user.name) is distinct from pg_catalog.lower(v_name) then
            raise exception 'Name does not match';
        end if;
        if v_user.phone is distinct from v_phone then raise exception 'Phone does not match'; end if;
        return v_user;
    end if;

    insert into public.users(id, name, phone, role)
    values (v_uid, v_name, v_phone, 'PASSENGER')
    returning * into v_user;
    return v_user;
end;
$function$;
