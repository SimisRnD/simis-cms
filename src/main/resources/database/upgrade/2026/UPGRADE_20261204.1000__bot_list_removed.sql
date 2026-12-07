-- Signatures an admin removed from bot_list. The startup merge of the shipped signature file
-- (WEB-INF/bot-list/bot-signatures.csv, see UpdateBotUserAgentListCommand) skips anything listed
-- here, so a removal is not undone by the next release. Stored lower-cased, because matching is
-- case-insensitive.

CREATE TABLE IF NOT EXISTS bot_list_removed (
  user_agent VARCHAR(255) PRIMARY KEY,
  removed TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP
);
