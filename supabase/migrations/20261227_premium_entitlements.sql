-- SAFEGO Premium entitlement foundation
-- Run this in the Supabase SQL Editor.
-- No payment provider is activated by this migration.

create table if not exists public.safego_user_entitlements (
    user_id uuid primary key references auth.users(id) on delete cascade,
    premium_family_location boolean not null default false,
    subscription_status text not null default 'inactive'
        check (subscription_status in ('inactive', 'active', 'past_due', 'cancelled', 'expired')),
    billing_provider text
        check (billing_provider is null or billing_provider in ('google_play', 'stripe', 'manual')),
    product_id text,
    external_subscription_id text,
    period_ends_at timestamptz,
    updated_at timestamptz not null default now()
);

alter table public.safego_user_entitlements enable row level security;

drop policy if exists "Users can read their own SAFEGO entitlement"
    on public.safego_user_entitlements;

create policy "Users can read their own SAFEGO entitlement"
    on public.safego_user_entitlements
    for select
    to authenticated
    using (user_id = (select auth.uid()));

-- Intentionally no INSERT, UPDATE, or DELETE policy for app users.
-- Entitlements must only be granted/changed by a trusted server-side payment
-- webhook or an administrator using a secure server-side credential.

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
        coalesce(e.premium_family_location, false),
        coalesce(e.subscription_status, 'inactive'),
        e.period_ends_at
    from (select 1) as seed
    left join public.safego_user_entitlements as e
        on e.user_id = (select auth.uid());
$$;

revoke all on function public.safego_get_my_entitlement() from public, anon;
grant execute on function public.safego_get_my_entitlement() to authenticated;
grant select on public.safego_user_entitlements to authenticated;
