-- SAFEGO: derive Google Play entitlement from the paid-through date.
-- This prevents an old "active" row from remaining active after its period ends.
-- Run this migration in the Supabase SQL Editor.

create or replace function public.safego_get_my_entitlement()
returns table (
    premium_family_location boolean,
    subscription_status text,
    period_ends_at timestamptz
)
language sql
stable
security invoker
set search_path = ''
as $$
    select
        coalesce(e.premium_family_location, false)
            and (
                e.billing_provider is distinct from 'google_play'
                or e.period_ends_at is null
                or e.period_ends_at > now()
            ) as premium_family_location,
        case
            when e.billing_provider = 'google_play'
                 and e.period_ends_at is not null
                 and e.period_ends_at <= now()
                then 'expired'
            else coalesce(e.subscription_status, 'inactive')
        end as subscription_status,
        e.period_ends_at
    from (select 1) as seed
    left join public.safego_user_entitlements as e
        on e.user_id = (select auth.uid());
$$;

revoke all on function public.safego_get_my_entitlement() from public, anon;
grant execute on function public.safego_get_my_entitlement() to authenticated;
