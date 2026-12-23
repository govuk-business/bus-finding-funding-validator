-- What a person decided about a draft. An approved draft is being published until the Funding admin says that the
-- funding data API has the scheme. Until then nothing about the draft can change, so trying again sends the same scheme.
alter table drafts drop constraint drafts_state_check;
alter table drafts add constraint drafts_state_check
  check (state in ('waiting-for-review', 'being-published', 'approved', 'rejected'));

-- The person's short reference in the Funding admin's list of staff, as for a check. The pattern keeps out an email
-- address.
alter table drafts add column decided_by text check (decided_by ~ '^[a-z0-9][a-z0-9-]{0,29}$');
-- The service that sent the decision, and the identifier of its token.
alter table drafts add column decided_by_service text;
alter table drafts add column decided_with_token text;
alter table drafts add column decided_at timestamptz;
-- The scheme's permanent identifier in the funding data API.
alter table drafts add column scheme_id text;
alter table drafts add column rejection_reason text check (char_length(rejection_reason) between 1 and 500);

alter table drafts add constraint draft_decided_says_who_and_when check (
  num_nonnulls(decided_by, decided_by_service, decided_with_token, decided_at)
    = case when state = 'waiting-for-review' then 0 else 4 end);
alter table drafts add constraint draft_approved_has_its_scheme check (
  (state in ('being-published', 'approved')) = (scheme_id is not null));
alter table drafts add constraint draft_rejected_says_why check ((state = 'rejected') = (rejection_reason is not null));

-- Two drafts are never published as the same scheme.
create unique index drafts_by_scheme on drafts (scheme_id) where scheme_id is not null;
