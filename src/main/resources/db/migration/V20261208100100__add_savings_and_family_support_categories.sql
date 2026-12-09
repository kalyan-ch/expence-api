-- ----------------------------------------------------------------------------
-- SAVINGS AND FAMILY SUPPORT CATEGORIES
-- Savings is money moved to your own savings, not spent, so like card payments
-- it is excluded from reports (the bill plan leaves savings out of expenditure
-- too). Family support is ordinary spending.
-- ----------------------------------------------------------------------------

INSERT INTO categories (name, kind, is_default, excluded) VALUES
  ('Savings',        'EXPENSE', true, true),
  ('Family support', 'EXPENSE', true, false)
ON CONFLICT (name, kind) DO UPDATE SET is_default = true, excluded = EXCLUDED.excluded;
