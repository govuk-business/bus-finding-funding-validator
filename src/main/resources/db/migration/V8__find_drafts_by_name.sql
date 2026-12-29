-- The name of a draft's scheme, to show and search by: what a person gave, or else the first one read. The database
-- works it out from the content whenever that changes, so it needs no code to keep it in step.
-- If a person has left the name blank, the one that was read stays, so that the draft can still be found.
alter table drafts add column scheme_name text generated always as (
  coalesce(
    jsonb_path_query_first(content, '$.items.name.correction ? (@.type() == "string")'),
    jsonb_path_query_first(content, '$.items.name.values[*].value ? (@.type() == "string")')
  ) #>> '{}') stored;
