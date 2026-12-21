-- The checks staff have asked for. It is also the list of work for the validator, which goes through it in order.
create table checks (
  id uuid primary key,
  -- Goes up with every change, so that two that are made at once cannot both be saved.
  version integer not null,
  address text not null,
  -- One of the codes in CheckState.
  state text not null check (state in ('waiting', 'being-checked', 'ready-for-review', 'could-not-be-checked')),
  -- One of the codes in CheckProblem.
  problem text check (problem in (
    'address-not-allowed', 'forbidden-by-site', 'not-found', 'refused', 'timed-out', 'site-failed', 'too-large',
    'not-readable', 'too-many-redirects', 'fetching-not-set-up', 'interrupted', 'validator-failed')),
  -- The latest attempt to fetch the page.
  page_fetch_id uuid references page_fetches,
  -- How many times it has been started, and the time before which it is not started again. While it is being checked,
  -- that is when it is taken to have been left part way through.
  starts integer not null,
  start_after timestamptz not null,
  -- The person's short reference in the Funding admin's list of staff. The pattern keeps out an email address.
  requested_by text not null check (requested_by ~ '^[a-z0-9][a-z0-9-]{0,29}$'),
  -- The service that asked, and the identifier of its token.
  requested_by_service text not null,
  requested_with_token text not null,
  requested_at timestamptz not null,
  finished_at timestamptz,
  constraint check_that_failed_says_why check ((state = 'could-not-be-checked') = (problem is not null)),
  constraint check_that_ended_says_when check (
    (state in ('ready-for-review', 'could-not-be-checked')) = (finished_at is not null)),
  constraint check_ready_for_review_has_its_page check (state <> 'ready-for-review' or page_fetch_id is not null)
);

-- An address is waiting or being checked only once.
create unique index checks_not_finished on checks (address) where finished_at is null;
create index checks_newest_first on checks (requested_at desc);
create index checks_by_person on checks (requested_by, requested_at desc);
