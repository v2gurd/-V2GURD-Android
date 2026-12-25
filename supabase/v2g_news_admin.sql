-- V2GURD: مدیریت پیام‌ها. در Supabase > SQL Editor اجرا شود (اجرای دوباره هم بی‌خطر است).
begin;

alter table public.v2g_news add column if not exists active boolean not null default true;
alter table public.v2g_news enable row level security;

revoke truncate, references, trigger on public.v2g_news from anon, authenticated;
grant select on public.v2g_news to anon;
grant select, insert, update, delete on public.v2g_news to authenticated;

-- کاربران فقط پیام‌های فعال را می‌بینند
drop policy if exists "read" on public.v2g_news;
create policy "read" on public.v2g_news for select to anon, authenticated using (active);

-- مدیر همه پیام‌ها را می‌بیند، ثبت، ویرایش و حذف می‌کند
drop policy if exists "admin" on public.v2g_news;
create policy "admin" on public.v2g_news for all to authenticated
  using (public.v2g_is_admin()) with check (public.v2g_is_admin());

commit;
