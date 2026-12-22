-- A scheme read from one or more pages, for a person to review. Its pages are the checks that point to it.
create table drafts (
  id uuid primary key,
  -- Goes up with every change, so that two that are made at once cannot both be saved.
  version integer not null,
  -- One of the codes in DraftState.
  state text not null check (state in ('waiting-for-review', 'approved', 'rejected')),
  -- The scheme in the funding data API's format, with an entry for each data item under its name in the API: its
  -- values, its mark, its evidence and any correction. See DraftContent. A new data item needs no change here.
  content jsonb not null check (jsonb_typeof(content) = 'object'),
  created_at timestamptz not null,
  -- When it was last built from its pages.
  built_at timestamptz not null
);

create index drafts_waiting on drafts (created_at) where state = 'waiting-for-review';

-- The draft the page is for. Asked for with one, the page is added to it. Asked for without, it starts one.
alter table checks add column draft_id uuid references drafts;
create index checks_by_draft on checks (draft_id) where draft_id is not null;

-- Two more reasons a page could not be checked, as a draft is built from the funding data API's description.
alter table checks drop constraint checks_problem_check;
alter table checks add constraint checks_problem_check check (problem in (
  'address-not-allowed', 'forbidden-by-site', 'not-found', 'refused', 'timed-out', 'site-failed', 'too-large',
  'not-readable', 'too-many-redirects', 'fetching-not-set-up', 'interrupted', 'validator-failed',
  'funding-data-not-set-up', 'funding-data-not-available'));
