-- What came of comparing each page of a run with the copy from the time before. All are null for a page that has not
-- ended, and for one that ended before pages were compared.
alter table reading_run_pages
  -- One of the codes in PageResult.
  add column result text check (result in ('first-reading', 'no-change', 'changed', 'could-not-be-read')),
  -- The fetch it was compared with.
  add column compared_with_id uuid references page_fetches,
  -- For a page that has changed: the names of the data items for which code reads something different, and the lines
  -- that differ. The lines are words of the two copies, so each list is removed when the copy it is from is. The rest
  -- is kept.
  add column changed_items text[],
  add column lines_removed text[],
  add column lines_added text[],
  add constraint page_result_fits_what_came_of_it check (
    result is null or (finished_at is not null and (result = 'could-not-be-read') = (problem is not null))),
  add constraint page_that_was_compared_says_with_what check (
    coalesce(result in ('no-change', 'changed'), false) = (compared_with_id is not null)),
  add constraint page_that_has_changed_says_how check (
    coalesce(result = 'changed', false) = (changed_items is not null)
    and (changed_items is not null or (lines_removed is null and lines_added is null)));

create index reading_run_pages_by_compared_with on reading_run_pages (compared_with_id)
  where compared_with_id is not null;
-- For finding the last time a page was read. An address that was read is never too long for an index.
create index reading_run_pages_read on reading_run_pages (address, finished_at desc)
  where finished_at is not null and problem is null;
