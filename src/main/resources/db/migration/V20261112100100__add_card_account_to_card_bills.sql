-- ----------------------------------------------------------------------------
-- CARD ACCOUNTS
-- A card payment pays into a credit card account, separate from the checking
-- account it is paid from. That card account is where the card's statements are
-- imported. Each existing card bill gets a credit card account named after it
-- (an existing credit card account of that name is reused), and month rows
-- copied from the bill take the same card.
-- Invariant: only a card payment has a card account.
-- ----------------------------------------------------------------------------

ALTER TABLE recurring_items ADD COLUMN card_account_id UUID REFERENCES accounts(id);
ALTER TABLE month_items     ADD COLUMN card_account_id UUID REFERENCES accounts(id);

INSERT INTO accounts (name, type, opening_balance, payment_account)
SELECT r.name, 'CREDIT_CARD', 0, false
FROM recurring_items r
WHERE r.kind = 'CARD_PAYMENT'
  AND NOT EXISTS (SELECT 1 FROM accounts a WHERE lower(a.name) = lower(r.name));

UPDATE recurring_items r SET card_account_id = a.id
FROM accounts a
WHERE r.kind = 'CARD_PAYMENT' AND a.type = 'CREDIT_CARD' AND lower(a.name) = lower(r.name);

UPDATE month_items m SET card_account_id = r.card_account_id
FROM recurring_items r
WHERE m.recurring_item_id = r.id AND m.kind = 'CARD_PAYMENT';

ALTER TABLE recurring_items ADD CONSTRAINT card_account_only_on_card_payment CHECK (kind = 'CARD_PAYMENT' OR card_account_id IS NULL);
ALTER TABLE month_items     ADD CONSTRAINT card_account_only_on_card_payment CHECK (kind = 'CARD_PAYMENT' OR card_account_id IS NULL);
