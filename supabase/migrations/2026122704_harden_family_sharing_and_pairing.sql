-- SAFEGO: make family sharing consent authoritative on the server and limit pairing-code guesses.
-- Existing user data is preserved. New control rows are created only when a user explicitly enables/disables sharing.

create table if not exists public.safego_sharing_controls (
    user_id uuid primary key references auth.users(id) on delete cascade,
    enabled boolean not null default false,
    updated_at timestamptz not null default now()
);

alter table public.safego_sharing_controls enable row level security;
revoke all on table public.safego_sharing_controls from anon, authenticated;

-- Preserve existing, explicitly enabled family shares during rollout.
insert into public.safego_sharing_controls (user_id, enabled, updated_at)
select child_user_id, true, now()
from public.safego_locations
where sharing_enabled = true
on conflict (user_id) do nothing;

create table if not exists public.safego_pairing_attempts (
    user_id uuid primary key references auth.users(id) on delete cascade,
    window_started_at timestamptz not null default now(),
    attempts integer not null default 0
);

alter table public.safego_pairing_attempts enable row level security;
revoke all on table public.safego_pairing_attempts from anon, authenticated;

create or replace function public.safego_set_sharing(p_enabled boolean)
returns boolean
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_user_id uuid := auth.uid();
begin
    if v_user_id is null or p_enabled is null then
        raise exception 'Anmeldung und gültige Freigabe erforderlich';
    end if;

    insert into public.safego_sharing_controls (user_id, enabled, updated_at)
    values (v_user_id, p_enabled, now())
    on conflict (user_id) do update
        set enabled = excluded.enabled,
            updated_at = now();

    if not p_enabled then
        update public.safego_locations
        set sharing_enabled = false,
            updated_at = now()
        where child_user_id = v_user_id;
    end if;

    return true;
end;
$function$;

revoke all on function public.safego_set_sharing(boolean) from public;
revoke all on function public.safego_set_sharing(boolean) from anon;
grant execute on function public.safego_set_sharing(boolean) to authenticated;

create or replace function public.safego_stop_sharing()
returns void
language plpgsql
security definer
set search_path = ''
as $function$
begin
    perform public.safego_set_sharing(false);
end;
$function$;

revoke all on function public.safego_stop_sharing() from public;
revoke all on function public.safego_stop_sharing() from anon;
grant execute on function public.safego_stop_sharing() to authenticated;

create or replace function public.safego_update_location(
    p_latitude double precision,
    p_longitude double precision,
    p_accuracy double precision
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_user_id uuid := auth.uid();
    v_sharing_enabled boolean;
begin
    if v_user_id is null
       or p_latitude is null
       or p_longitude is null
       or p_accuracy is null
       or p_latitude not between -90 and 90
       or p_longitude not between -180 and 180
       or p_accuracy not between 0 and 10000 then
        return false;
    end if;

    -- Lock the consent row. This serializes uploads with stop-sharing requests:
    -- if stop-sharing wins, a queued upload sees enabled=false and cannot re-enable it.
    select enabled
    into v_sharing_enabled
    from public.safego_sharing_controls
    where user_id = v_user_id
    for update;

    if not coalesce(v_sharing_enabled, false) then
        return false;
    end if;

    insert into public.safego_locations (
        child_user_id, latitude, longitude, accuracy_m, updated_at, sharing_enabled
    )
    values (
        v_user_id, p_latitude, p_longitude, p_accuracy, now(), true
    )
    on conflict (child_user_id) do update set
        latitude = excluded.latitude,
        longitude = excluded.longitude,
        accuracy_m = excluded.accuracy_m,
        updated_at = now(),
        sharing_enabled = true;

    return true;
end;
$function$;

revoke all on function public.safego_update_location(double precision, double precision, double precision) from public;
revoke all on function public.safego_update_location(double precision, double precision, double precision) from anon;
grant execute on function public.safego_update_location(double precision, double precision, double precision) to authenticated;

create or replace function public.safego_redeem_pairing_code(p_code text)
returns boolean
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_user_id uuid := auth.uid();
    v_child uuid;
    v_id uuid;
    v_attempts integer;
begin
    if v_user_id is null or p_code is null then
        return false;
    end if;

    -- At most 10 redemption attempts per account in each rolling 15-minute window.
    insert into public.safego_pairing_attempts (user_id, window_started_at, attempts)
    values (v_user_id, now(), 1)
    on conflict (user_id) do update
        set window_started_at = case
                when public.safego_pairing_attempts.window_started_at <= now() - interval '15 minutes'
                    then now()
                else public.safego_pairing_attempts.window_started_at
            end,
            attempts = case
                when public.safego_pairing_attempts.window_started_at <= now() - interval '15 minutes'
                    then 1
                else public.safego_pairing_attempts.attempts + 1
            end
    returning attempts into v_attempts;

    if v_attempts > 10 then
        return false;
    end if;

    if upper(trim(p_code)) !~ '^[0-9A-F]{8}$' then
        return false;
    end if;

    select id, child_user_id
    into v_id, v_child
    from public.safego_pairing_codes
    where code_hash = encode(
        digest(convert_to(upper(trim(p_code)), 'UTF8'), 'sha256'),
        'hex'
    )
      and used_at is null
      and expires_at > now()
    for update;

    if v_id is null or v_child = v_user_id then
        return false;
    end if;

    update public.safego_pairing_codes
    set used_at = now()
    where id = v_id;

    insert into public.safego_family_links (child_user_id, parent_user_id)
    values (v_child, v_user_id)
    on conflict (child_user_id, parent_user_id) do nothing;

    return true;
end;
$function$;

revoke all on function public.safego_redeem_pairing_code(text) from public;
revoke all on function public.safego_redeem_pairing_code(text) from anon;
grant execute on function public.safego_redeem_pairing_code(text) to authenticated;
