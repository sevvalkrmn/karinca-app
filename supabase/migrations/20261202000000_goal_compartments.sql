-- Karınca — goals become compartments of the Kumbara (Phase 4).
--
-- A piggy_bank_entries row may now belong to a goal (goal_id). A goal's saved amount is
-- SUM(amount) over its rows; rows with goal_id null are the Kumbara's free part. The
-- ledger stays append-only. goals.current_amount / last_evaluated_date become legacy:
-- the app migrates current_amount into a goal_deposit row once (deterministic id), and
-- never writes them again.
--
-- Apply this together with the app release that ships the compartment model: older app
-- builds don't know the new reasons.

alter table public.piggy_bank_entries
    add column goal_id uuid references public.goals (id) on delete cascade;

create index piggy_bank_entries_goal_id_idx on public.piggy_bank_entries (goal_id);

alter table public.piggy_bank_entries drop constraint piggy_bank_entries_reason_check;
alter table public.piggy_bank_entries add constraint piggy_bank_entries_reason_check
    check (reason in (
        'salary_limit_diff', 'monthly_leftover', 'overspend_withdrawal', 'overspend_reversal',
        'manual_deposit', 'goal_deposit', 'goal_transfer', 'goal_release'
    ));

-- Goal rows must point at one of the user's own goals; goal reasons must carry a goal
-- except the free-Kumbara side of a goal_transfer pair.
alter table public.piggy_bank_entries add constraint piggy_bank_entries_goal_reason_check
    check (
        (reason in ('goal_deposit', 'goal_release') and goal_id is not null)
        or reason = 'goal_transfer'
        or (reason not in ('goal_deposit', 'goal_transfer', 'goal_release') and goal_id is null)
    );

drop policy piggy_bank_entries_insert_own on public.piggy_bank_entries;
create policy piggy_bank_entries_insert_own on public.piggy_bank_entries
    for insert with check (
        auth.uid() = user_id
        and (
            goal_id is null
            or exists (select 1 from public.goals g where g.id = goal_id and g.user_id = auth.uid())
        )
    );
