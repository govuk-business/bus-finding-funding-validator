-- When what a changed page means for its schemes was worked out. Null while it is still to do, so that neither a restart
-- nor a funding data API that is down can lose a change. It is left null for the pages that have changed already, so that
-- those are proposed too.
alter table reading_run_pages add column proposed_at timestamptz;
create index reading_run_pages_to_propose on reading_run_pages (finished_at)
  where result = 'changed' and proposed_at is null;

-- A change to a published scheme for a person to decide about, because its page has changed.
create table proposed_changes (
  id uuid primary key,
  -- Goes up with every change, so that two that are made at once cannot both be saved.
  version integer not null,
  -- The scheme's permanent identifier in the funding data API, and its name there when the change was found.
  scheme_id text not null,
  scheme_name text not null,
  address text not null,
  state text not null check (state in ('waiting-for-review', 'rejected', 'withdrawn')),
  -- The ProposedChangeContent, as JSON. It has words of both copies of the page, so once the proposal has ended it is
  -- removed when either copy is.
  content jsonb,
  -- The copy it was read from, and the one from before the page first changed.
  page_fetch_id uuid not null references page_fetches,
  compared_with_id uuid not null references page_fetches,
  found_at timestamptz not null,
  updated_at timestamptz not null,
  -- The person's short reference in the Funding admin's list of staff, as for a draft. The pattern keeps out an email
  -- address.
  decided_by text check (decided_by ~ '^[a-z0-9][a-z0-9-]{0,29}$'),
  decided_by_service text,
  decided_with_token text,
  decided_at timestamptz,
  rejection_reason text check (char_length(rejection_reason) between 1 and 500),
  constraint proposed_change_waiting_has_content check (state <> 'waiting-for-review' or content is not null),
  constraint proposed_change_decided_says_who_and_when check (
    num_nonnulls(decided_by, decided_by_service, decided_with_token, decided_at)
      = case when state = 'rejected' then 4 else 0 end),
  constraint proposed_change_rejected_says_why check ((state = 'rejected') = (rejection_reason is not null))
);

-- A scheme has at most one open proposal.
create unique index proposed_changes_one_open_for_scheme on proposed_changes (scheme_id)
  where state = 'waiting-for-review';
-- For keeping the copies an open proposal needs, and for removing a fetch.
create index proposed_changes_by_fetch on proposed_changes (page_fetch_id);
create index proposed_changes_by_compared_with on proposed_changes (compared_with_id);
