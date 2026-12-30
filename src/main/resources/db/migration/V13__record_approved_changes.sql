-- A person can approve a proposed change, once the scheme is changed in the funding data API.
alter table proposed_changes
  drop constraint proposed_changes_state_check,
  drop constraint proposed_change_decided_says_who_and_when,
  add constraint proposed_changes_state_check
    check (state in ('waiting-for-review', 'approved', 'rejected', 'withdrawn')),
  add constraint proposed_change_decided_says_who_and_when check (
    num_nonnulls(decided_by, decided_by_service, decided_with_token, decided_at)
      = case when state in ('approved', 'rejected') then 4 else 0 end);
