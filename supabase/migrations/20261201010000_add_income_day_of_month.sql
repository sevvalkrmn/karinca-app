-- Karınca — salary arrives on the user's own payday, not always on the 1st.
--
-- income_day_of_month (1-31, clamped to the month's last day) drives:
--   - the date of the auto-generated salary transaction,
--   - the budget period: from one payday to the day before the next. The month-end
--     Kumbara sweep (monthly_leftover) settles that period when the next salary lands,
--     instead of on the calendar month boundary — otherwise someone paid on the 15th
--     would have everything swept away on the 1st, two weeks before their money arrives.
-- The default of 1 keeps every existing profile (and older app versions, which don't
-- send the column) on exactly the old calendar-month behavior.

alter table public.profiles
    add column income_day_of_month smallint not null default 1
    check (income_day_of_month between 1 and 31);

-- First salary at profile creation: dated on the most recent payday (today or earlier),
-- and the "already spent since your salary" amount lands inside that same period.
-- Otherwise identical to 20260803000000_fix_already_spent_kumbara_math.sql.
create or replace function public.settle_initial_income()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_income numeric(12, 2) := new.regular_monthly_income;
  v_today date := (now() at time zone 'Europe/Istanbul')::date;
  v_day int := coalesce(new.income_day_of_month, 1);
  v_this_month date := date_trunc('month', v_today)::date;
  v_prev_month date := (date_trunc('month', v_today) - interval '1 month')::date;
  v_payday date;
  v_month date;
  v_already_spent numeric(12, 2) := coalesce(new.initial_already_spent_amount, 0);
  v_delta numeric(12, 2);
  v_income_category_id uuid := 'f7a0e280-296e-4b37-876a-89611afea4be';
  v_other_expense_category_id uuid := '9e401573-b7e3-452d-9924-49b8b5b87bfe';
begin
  if v_income is null or v_income <= 0 then
    return new;
  end if;

  -- This month's payday, clamped to the month's last day; if it hasn't come yet, the
  -- most recent one was last month's.
  v_payday := v_this_month + (least(v_day, extract(day from (v_this_month + interval '1 month' - interval '1 day'))::int) - 1);
  if v_payday > v_today then
    v_payday := v_prev_month + (least(v_day, extract(day from (v_this_month - interval '1 day'))::int) - 1);
  end if;
  v_month := date_trunc('month', v_payday)::date;

  insert into public.transactions (id, user_id, category_id, type, amount, occurred_at, source, updated_at)
  values (gen_random_uuid(), new.id, v_income_category_id, 'income', v_income, v_payday, 'auto_monthly_income', now());

  if v_already_spent > 0 then
    insert into public.transactions (id, user_id, category_id, type, amount, occurred_at, source, updated_at)
    values (gen_random_uuid(), new.id, v_other_expense_category_id, 'expense', least(v_already_spent, v_income), v_payday, 'onboarding_already_spent', now());
  end if;

  if new.reference_type = 'limit' and new.reference_amount is not null then
    v_delta := v_income - least(greatest(v_already_spent, new.reference_amount), v_income);
    if v_delta > 0 then
      insert into public.piggy_bank_entries (id, user_id, amount, reason, updated_at)
      values (gen_random_uuid(), new.id, v_delta, 'salary_limit_diff', now());
    end if;
  end if;

  update public.profiles set last_auto_income_month = v_month where id = new.id;

  return new;
end;
$$;
