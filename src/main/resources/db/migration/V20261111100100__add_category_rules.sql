-- ----------------------------------------------------------------------------
-- CATEGORY RULES AND EXCLUDED CATEGORIES
-- A rule files every transaction whose merchant contains `pattern` (normalised:
-- lower case, words of two or more letters) under its category, when the
-- category's kind matches the transaction's type.
-- An excluded category is money moving between your own accounts, such as a
-- card payment: it shows on both statements, so reports leave it out to avoid
-- counting the same spending twice.
-- ----------------------------------------------------------------------------

ALTER TABLE categories ADD COLUMN excluded BOOLEAN NOT NULL DEFAULT false;

INSERT INTO categories (name, kind, is_default, excluded) VALUES
  ('Card payment', 'EXPENSE', true, true),
  ('Card payment', 'INCOME',  true, true)
ON CONFLICT (name, kind) DO UPDATE SET excluded = true;

CREATE TABLE category_rules (
  id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  pattern     TEXT NOT NULL UNIQUE CHECK (pattern <> ''),
  category_id UUID NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- How card issuers and banks label a card payment: on the card statement (money in) ...
INSERT INTO category_rules (pattern, category_id)
SELECT p, id FROM categories, unnest(ARRAY['payment thank you', 'autopay payment']) AS p
WHERE name = 'Card payment' AND kind = 'INCOME';

-- ... and on the checking statement (money out).
INSERT INTO category_rules (pattern, category_id)
SELECT p, id FROM categories,
       unnest(ARRAY['credit crd', 'payment to chase card', 'american express ach pmt', 'amex epayment', 'discover payment']) AS p
WHERE name = 'Card payment' AND kind = 'EXPENSE';
