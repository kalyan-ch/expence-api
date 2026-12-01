-- ----------------------------------------------------------------------------
-- STARTER RULES
-- Common merchants filed under the default expense categories, so a first import
-- is mostly categorised without any setup. Patterns are normalised the way
-- descriptions are matched: lower case, words of two or more letters. The
-- longest matching pattern wins, so "uber eats" (Dining) beats "uber"
-- (Transport). The user can delete any of them, and their own rules for the
-- same pattern replace these.
-- Adds a Travel category, which card statements use often.
-- ----------------------------------------------------------------------------

INSERT INTO categories (name, kind, is_default) VALUES ('Travel', 'EXPENSE', true)
ON CONFLICT (name, kind) DO NOTHING;

INSERT INTO category_rules (pattern, category_id)
SELECT s.pattern, c.id
FROM (VALUES
  ('trader joe', 'Groceries'), ('whole foods', 'Groceries'), ('wholefds', 'Groceries'), ('safeway', 'Groceries'),
  ('kroger', 'Groceries'), ('costco', 'Groceries'), ('aldi', 'Groceries'), ('wegmans', 'Groceries'),
  ('sprouts', 'Groceries'), ('publix', 'Groceries'), ('instacart', 'Groceries'), ('stop shop', 'Groceries'),
  ('market basket', 'Groceries'), ('hannaford', 'Groceries'), ('star market', 'Groceries'), ('patel brothers', 'Groceries'),

  ('starbucks', 'Dining'), ('dunkin', 'Dining'), ('mcdonald', 'Dining'), ('chipotle', 'Dining'),
  ('sweetgreen', 'Dining'), ('panera', 'Dining'), ('chick fil', 'Dining'), ('taco bell', 'Dining'),
  ('domino', 'Dining'), ('doordash', 'Dining'), ('grubhub', 'Dining'), ('uber eats', 'Dining'),
  ('tst', 'Dining'), ('restaurant', 'Dining'), ('cafe', 'Dining'), ('pizza', 'Dining'),

  ('uber', 'Transport'), ('lyft', 'Transport'), ('shell', 'Transport'), ('chevron', 'Transport'),
  ('exxon', 'Transport'), ('exxonmobil', 'Transport'), ('mobil', 'Transport'), ('sunoco', 'Transport'),
  ('citgo', 'Transport'), ('arco', 'Transport'), ('valero', 'Transport'), ('costco gas', 'Transport'),
  ('zpass', 'Transport'), ('mbta', 'Transport'), ('clipper', 'Transport'), ('parking', 'Transport'),

  ('delta air', 'Travel'), ('united airlines', 'Travel'), ('american airlines', 'Travel'), ('southwest', 'Travel'),
  ('jetblue', 'Travel'), ('alaska air', 'Travel'), ('airbnb', 'Travel'), ('marriott', 'Travel'),
  ('hilton', 'Travel'), ('hyatt', 'Travel'), ('expedia', 'Travel'), ('amtrak', 'Travel'),

  ('netflix', 'Entertainment'), ('spotify', 'Entertainment'), ('hulu', 'Entertainment'), ('disney plus', 'Entertainment'), ('disneyplus', 'Entertainment'),
  ('hbo max', 'Entertainment'), ('youtube', 'Entertainment'), ('amc', 'Entertainment'), ('regal', 'Entertainment'),
  ('steam', 'Entertainment'), ('playstation', 'Entertainment'), ('xbox', 'Entertainment'), ('ticketmaster', 'Entertainment'),

  ('comcast', 'Utilities'), ('xfinity', 'Utilities'), ('verizon', 'Utilities'), ('eversource', 'Utilities'),
  ('national grid', 'Utilities'), ('spectrum', 'Utilities'), ('pg', 'Utilities'),

  ('cvs', 'Health'), ('walgreens', 'Health'), ('rite aid', 'Health'), ('pharmacy', 'Health'),

  ('amazon', 'Shopping'), ('amzn', 'Shopping'), ('target', 'Shopping'), ('walmart', 'Shopping'),
  ('best buy', 'Shopping'), ('ikea', 'Shopping'), ('home depot', 'Shopping'), ('lowe', 'Shopping'),
  ('etsy', 'Shopping'), ('ebay', 'Shopping'), ('nordstrom', 'Shopping'), ('macy', 'Shopping')
) AS s(pattern, category)
JOIN categories c ON c.name = s.category AND c.kind = 'EXPENSE'
ON CONFLICT (pattern) DO NOTHING;
