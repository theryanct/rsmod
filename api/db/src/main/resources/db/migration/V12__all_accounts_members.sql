-- Every account on this private server is a member (Ryan, 2026-11-29). The client derives
-- members-only UI (e.g. 8 Grand Exchange slots instead of 3) from the login response member flag,
-- which comes from accounts.members. New accounts get members = 1 from the account INSERT
-- (CharacterAccountRepository); SQLite cannot change a column default in place.
UPDATE accounts SET members = 1;
