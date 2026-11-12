-- ----------------------------------------------------------------------------
-- SCHEDULED ON
-- The day a bill's payment is set up to go out (a scheduled or autopay
-- payment). Reminders skip a bill that has one. When the day arrives the bill
-- is marked paid on that day. Per month only: each month starts unscheduled.
-- ----------------------------------------------------------------------------

ALTER TABLE month_items ADD COLUMN scheduled_on DATE;
