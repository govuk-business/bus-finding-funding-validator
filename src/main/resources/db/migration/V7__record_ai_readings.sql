-- What came of asking the AI reader to read the copy of a page. There is one for each copy it was asked to read, and
-- none while the AI reader is switched off. A draft that is built again uses the reply kept here, so the reader is
-- asked once for each copy.
create table ai_readings (
  id uuid primary key,
  -- The copy that was read.
  page_fetch_id uuid not null unique references page_fetches,
  -- One of the codes in AiOutcome.
  outcome text not null check (outcome in ('read', 'failed')),
  read_at timestamptz not null,
  -- How long the reader took, in milliseconds.
  took_ms integer not null check (took_ms >= 0),
  -- The rest is for a page that was read. What read it, and the version of the instructions it was given.
  model text,
  instructions_version text,
  -- The size of what was sent and of what came back, in tokens as the model counts them.
  request_size integer check (request_size >= 0),
  reply_size integer check (reply_size >= 0),
  -- The reply as the reader gave it, before code checks it. See AiReply. It has sentences of the page in it, so it is
  -- removed when the copy of the page is. The rest of the record is kept.
  reply jsonb check (jsonb_typeof(reply) = 'object'),
  reply_removed_at timestamptz,
  constraint ai_reading_that_was_read_has_its_details check (
    case when outcome = 'read'
      then num_nonnulls(model, instructions_version, request_size, reply_size) = 4
        and (reply is null) = (reply_removed_at is not null)
      else num_nonnulls(model, instructions_version, request_size, reply_size, reply, reply_removed_at) = 0
    end)
);
