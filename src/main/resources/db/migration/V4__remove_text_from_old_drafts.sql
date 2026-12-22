-- When the text from a draft's pages was taken out of its content: the site's words for each value, the evidence for
-- each value and the parts to read. The values, marks and corrections stay. After that the draft is never built again.
alter table drafts add column text_removed_at timestamptz;

create index drafts_with_text on drafts (created_at) where text_removed_at is null;
