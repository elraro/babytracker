-- +goose Up
-- How the baby is fed, so the app shows only the feeding actions that apply (docs/DATABASE.md).
-- NULL: not given, shown as mixed (everything).
ALTER TABLE babies ADD COLUMN feeding text CHECK (feeding IN ('breast','mixed','formula'));

-- +goose Down
ALTER TABLE babies DROP COLUMN feeding;
