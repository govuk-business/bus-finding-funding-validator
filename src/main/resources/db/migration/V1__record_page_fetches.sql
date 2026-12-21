-- Each attempt to fetch a page from an outside site: what came of it, and the copy of the page if it was read.
create table page_fetches (
  id uuid primary key,
  requested_address text not null,
  -- One of the codes in FetchOutcome.
  outcome text not null check (outcome in (
    'read', 'address-not-allowed', 'forbidden-by-site', 'not-found', 'refused', 'timed-out', 'site-failed',
    'too-large', 'not-readable', 'too-many-redirects')),
  -- The status of the answer that led to the outcome. Null if the site gave none, or was not asked.
  status_code integer,
  fetched_at timestamptz not null,
  -- The rest is for a page that was read. The address is the one it came from, after any redirects.
  final_address text,
  -- The SHA-256 of the page's text. It is kept when the copy is removed, to tell whether the page has changed since.
  fingerprint text check (fingerprint ~ '^[0-9a-f]{64}$'),
  copy text,
  copy_removed_at timestamptz,
  constraint page_that_was_read_has_its_details check (
    case when outcome = 'read'
      then final_address is not null and fingerprint is not null and (copy is null) = (copy_removed_at is not null)
      else final_address is null and fingerprint is null and copy is null and copy_removed_at is null
    end)
);

-- For finding the copies that have been kept for long enough.
create index page_fetches_with_copy on page_fetches (fetched_at) where copy is not null;
