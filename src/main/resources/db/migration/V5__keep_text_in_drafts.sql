-- The text a draft holds from its pages is kept until the team agrees how long to keep it, so the time it was removed
-- is no longer recorded. Nothing had been removed: V4 was never deployed.
drop index drafts_with_text;
alter table drafts drop column text_removed_at;
