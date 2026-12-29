-- Each reading is now saved under the reader that was asked: a model, or the made-up reader. A draft uses only what the
-- reader that is set has read, so one model's suggestions are never taken for another's. Until now there was only the
-- made-up reader.
alter table ai_readings add column reader text;
update ai_readings set reader = 'made-up';
alter table ai_readings alter column reader set not null;
alter table ai_readings drop constraint ai_readings_page_fetch_id_key;
alter table ai_readings add constraint ai_readings_one_for_each_reader unique (page_fetch_id, reader);

-- Why a page was not read. These are the codes in AiOutcome.
alter table ai_readings drop constraint ai_readings_outcome_check;
alter table ai_readings add constraint ai_readings_outcome_check check (outcome in (
  'read', 'took-too-long', 'busy', 'declined', 'cut-short', 'page-too-long', 'monthly-limit-reached', 'failed'));

-- What each call to an AI model cost, for the monthly limit. It does not point to the page or the reading, which are
-- deleted with a draft, as what was spent has still been spent.
create table ai_calls (
  id uuid primary key,
  called_at timestamptz not null,
  model text not null,
  -- In millionths of a US dollar. Where a call was not answered, it is the most that the call could have cost.
  cost_microdollars bigint not null check (cost_microdollars > 0)
);
create index ai_calls_called_at on ai_calls (called_at);
