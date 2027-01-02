-- Texts to resellers (PI19, ADR 0028, 19): whether a reseller is texted. Nobody is until the owner says so.
-- Expand-only (ADR 0009): the previous release (V37) adds and changes resellers without it.

-- A pod of the previous release may be serving while this runs. This locks reseller against everyone,
-- who reads it too, until the file is done: every link and every order waits that long, and then goes
-- on. No row is rewritten for a constant default, so that is a moment. It is alone in its file so that
-- it asks for no other table while everyone waits for this one.
ALTER TABLE reseller ADD COLUMN sms BOOLEAN NOT NULL DEFAULT false;
