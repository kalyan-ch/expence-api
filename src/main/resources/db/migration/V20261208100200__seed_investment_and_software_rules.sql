-- ----------------------------------------------------------------------------
-- INVESTMENT AND SOFTWARE RULES
-- Money sent to a brokerage is put away, not spent: filed under Savings, which
-- reports exclude. Cloud storage, software and AI tools are monthly service
-- bills: filed under Utilities. Apple's APPLE.COM/BILL is left out on purpose:
-- one merchant line covers iCloud, Apple Music and app purchases alike.
-- Rules only file money out, so a withdrawal back from a brokerage is untouched.
-- ----------------------------------------------------------------------------

INSERT INTO category_rules (pattern, category_id)
SELECT s.pattern, c.id
FROM (VALUES
  ('vanguard', 'Savings'), ('fidelity', 'Savings'), ('schwab', 'Savings'), ('robinhood', 'Savings'),
  ('etrade', 'Savings'), ('wealthfront', 'Savings'), ('betterment', 'Savings'), ('coinbase', 'Savings'),
  ('acorns', 'Savings'),

  ('google one', 'Utilities'), ('microsoft', 'Utilities'), ('adobe', 'Utilities'), ('dropbox', 'Utilities'),
  ('github', 'Utilities'), ('openai', 'Utilities'), ('chatgpt', 'Utilities'), ('anthropic', 'Utilities'),
  ('claude ai', 'Utilities')
) AS s(pattern, category)
JOIN categories c ON c.name = s.category AND c.kind = 'EXPENSE'
ON CONFLICT (pattern) DO NOTHING;
