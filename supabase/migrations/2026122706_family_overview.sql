-- SAFEGO: return only the currently authenticated user's linked family counterpart.
create or replace function public.safego_get_my_family()
returns table (
    family_role text,
    linked_user_id uuid,
    linked_email text
)
language sql
stable
security definer
set search_path = ''
as $$
    select
        case when l.parent_user_id = (select auth.uid()) then 'parent' else 'child' end,
        case when l.parent_user_id = (select auth.uid()) then l.child_user_id else l.parent_user_id end,
        case
            when u.email is null then null
            else left(u.email, 1) || '•••@' || split_part(u.email, '@', 2)
        end
    from public.safego_family_links as l
    join auth.users as u
      on u.id = case
          when l.parent_user_id = (select auth.uid()) then l.child_user_id
          else l.parent_user_id
      end
    where l.parent_user_id = (select auth.uid())
       or l.child_user_id = (select auth.uid())
    order by l.parent_user_id, l.child_user_id
    limit 1;
$$;

revoke all on function public.safego_get_my_family() from public, anon;
grant execute on function public.safego_get_my_family() to authenticated;
