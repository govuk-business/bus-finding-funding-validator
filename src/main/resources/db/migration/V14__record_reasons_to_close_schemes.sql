-- A page that has gone: its site says there is no such page, or sends the reader to its home page instead.
alter table reading_run_pages
  drop constraint reading_run_pages_result_check,
  add constraint reading_run_pages_result_check
    check (result in ('first-reading', 'no-change', 'changed', 'gone', 'could-not-be-read')),
  -- When the page was first found to have gone in this run. It is read again on another day before that is its result.
  add column first_gone_at timestamptz;

-- What a page that has gone means for its schemes is worked out in the same way as for one that has changed.
drop index reading_run_pages_to_propose;
create index reading_run_pages_to_propose on reading_run_pages (finished_at)
  where result in ('changed', 'gone') and proposed_at is null;

-- A proposal can now be to close the scheme too. It can have more than one reason, so that a scheme is on the list once.
alter table proposed_changes
  -- Both are null if the page has not changed.
  alter column page_fetch_id drop not null,
  alter column compared_with_id drop not null,
  -- The fetch that found that the page had gone.
  add column page_gone_id uuid references page_fetches,
  -- The closing date that was published, and that has passed.
  add column closing_date_passed date,
  add constraint proposed_change_was_compared_with_a_copy
    check ((page_fetch_id is null) = (compared_with_id is null)),
  add constraint proposed_change_has_reason
    check (num_nonnulls(page_fetch_id, page_gone_id, closing_date_passed) > 0);

create index proposed_changes_by_page_gone on proposed_changes (page_gone_id) where page_gone_id is not null;
-- For not proposing again what a person has decided about.
create index proposed_changes_by_scheme on proposed_changes (scheme_id);
