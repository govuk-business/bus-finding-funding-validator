-- Each time the validator goes through the pages of the published schemes, by itself, and what came of each page. It is
-- also the list of work for a run, so that one that is interrupted carries on where it stopped.
create table reading_runs (
  id uuid primary key,
  started_at timestamptz not null,
  finished_at timestamptz
);

-- Only one run can be under way.
create unique index reading_runs_not_finished on reading_runs ((true)) where finished_at is null;
create index reading_runs_newest_first on reading_runs (started_at desc);

create table reading_run_pages (
  id uuid primary key,
  -- Goes up with every change, so that two that are made at once cannot both be saved.
  version integer not null,
  run_id uuid not null references reading_runs,
  address text not null,
  -- The IDs of the published schemes whose page this is. Several can share one.
  scheme_ids text[] not null check (cardinality(scheme_ids) > 0),
  -- How many times it has been started, and the time before which it is not started again. While it is being read,
  -- that is when it is taken to have been left part way through.
  starts integer not null,
  start_after timestamptz not null,
  -- The latest attempt to fetch the page.
  page_fetch_id uuid references page_fetches,
  -- One of the codes in CheckProblem. Null once it has ended if the page was read.
  problem text check (problem in (
    'address-not-allowed', 'forbidden-by-site', 'not-found', 'refused', 'timed-out', 'site-failed', 'too-large',
    'not-readable', 'too-many-redirects', 'interrupted', 'validator-failed')),
  finished_at timestamptz,
  constraint page_with_problem_has_ended check (problem is null or finished_at is not null),
  constraint page_that_was_read_has_its_fetch check (
    finished_at is null or problem is not null or page_fetch_id is not null)
);

create index reading_run_pages_by_run on reading_run_pages (run_id);
-- For keeping the latest copy of each page, and for removing a fetch.
create index reading_run_pages_by_fetch on reading_run_pages (page_fetch_id) where page_fetch_id is not null;
create index reading_run_pages_not_finished on reading_run_pages (start_after) where finished_at is null;
