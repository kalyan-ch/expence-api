-- ----------------------------------------------------------------------------
-- SUBSCRIPTIONS
-- Every recurring charge in one place: what it costs, how often, what it is
-- charged to and when it renews. `match_pattern` (normalised like a category
-- rule) finds its charges among imported transactions, which gives the last
-- charge and shows price changes.
-- A dismissed suggestion is a repeating merchant the user said is not a
-- subscription; it is never suggested again.
-- ----------------------------------------------------------------------------

CREATE TABLE subscriptions (
  id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  name          TEXT NOT NULL CHECK (name <> ''),
  amount        NUMERIC(19,4) NOT NULL CHECK (amount > 0),
  cycle         TEXT NOT NULL CHECK (cycle IN ('WEEKLY','MONTHLY','QUARTERLY','YEARLY')),
  next_renewal  DATE,
  account_id    UUID REFERENCES accounts(id),
  category_id   UUID REFERENCES categories(id) ON DELETE SET NULL,
  match_pattern TEXT,
  active        BOOLEAN NOT NULL DEFAULT true,
  cancelled_on  DATE,
  notes         TEXT,
  created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT cancelled_has_a_date CHECK (active OR cancelled_on IS NOT NULL)
);

CREATE TRIGGER subscriptions_set_updated_at BEFORE UPDATE ON subscriptions
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE subscription_dismissals (
  merchant_key TEXT PRIMARY KEY,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
