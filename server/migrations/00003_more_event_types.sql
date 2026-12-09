-- +goose Up
-- Breastfeeding, medicines, temperature, foods, milestones and vaccines (docs/DATABASE.md).
ALTER TABLE events
  ADD COLUMN breast_side     text CHECK (breast_side IN ('left','right','both')),
  -- Tenths of a degree Celsius: 375 = 37.5 °C.
  ADD COLUMN temperature_c10 int  CHECK (temperature_c10 BETWEEN 300 AND 450),
  -- What was given, eaten or reached: "Vitamin D", "Banana", "Rolls over", "MMR".
  ADD COLUMN name            text CHECK (length(name) BETWEEN 1 AND 100),
  ADD COLUMN dose            text CHECK (length(dose) BETWEEN 1 AND 100);

ALTER TABLE events DROP CONSTRAINT events_type_check;
ALTER TABLE events ADD CONSTRAINT events_type_check CHECK (type IN (
  'bottle','diaper','sleep','measurement','note',
  'breastfeed','medication','temperature','food','milestone','vaccine'));

-- Which columns each type carries; every other type-specific column is NULL.
ALTER TABLE events DROP CONSTRAINT events_check1;
ALTER TABLE events ADD CONSTRAINT events_type_fields CHECK (
  (type = 'bottle'      AND amount_ml IS NOT NULL
      AND num_nonnulls(diaper_kind, sleep_kind, weight_g, height_mm, head_mm,
                       breast_side, temperature_c10, name, dose) = 0) OR
  (type = 'diaper'      AND diaper_kind IS NOT NULL AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, sleep_kind, weight_g, height_mm, head_mm,
                       breast_side, temperature_c10, name, dose) = 0) OR
  (type = 'sleep'       AND sleep_kind IS NOT NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, weight_g, height_mm, head_mm,
                       breast_side, temperature_c10, name, dose) = 0) OR
  (type = 'measurement' AND num_nonnulls(weight_g, height_mm, head_mm) >= 1 AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, sleep_kind,
                       breast_side, temperature_c10, name, dose) = 0) OR
  (type = 'note'        AND notes IS NOT NULL AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, sleep_kind, weight_g, height_mm, head_mm,
                       breast_side, temperature_c10, name, dose) = 0) OR
  (type = 'breastfeed'  AND breast_side IS NOT NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, sleep_kind, weight_g, height_mm, head_mm,
                       temperature_c10, name, dose) = 0) OR
  (type = 'medication'  AND name IS NOT NULL AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, sleep_kind, weight_g, height_mm, head_mm,
                       breast_side, temperature_c10) = 0) OR
  (type = 'temperature' AND temperature_c10 IS NOT NULL AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, sleep_kind, weight_g, height_mm, head_mm,
                       breast_side, name, dose) = 0) OR
  (type IN ('food','milestone','vaccine') AND name IS NOT NULL AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, sleep_kind, weight_g, height_mm, head_mm,
                       breast_side, temperature_c10, dose) = 0)
);

-- +goose Down
-- Fails while events of the new types exist: they are never deleted to go back.
ALTER TABLE events DROP CONSTRAINT events_type_fields;
ALTER TABLE events DROP CONSTRAINT events_type_check;
ALTER TABLE events ADD CONSTRAINT events_type_check
  CHECK (type IN ('bottle','diaper','sleep','measurement','note'));
ALTER TABLE events ADD CONSTRAINT events_check1 CHECK (
  (type = 'bottle'      AND amount_ml IS NOT NULL
      AND num_nonnulls(diaper_kind, sleep_kind, weight_g, height_mm, head_mm) = 0) OR
  (type = 'diaper'      AND diaper_kind IS NOT NULL AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, sleep_kind, weight_g, height_mm, head_mm) = 0) OR
  (type = 'sleep'       AND sleep_kind IS NOT NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, weight_g, height_mm, head_mm) = 0) OR
  (type = 'measurement' AND num_nonnulls(weight_g, height_mm, head_mm) >= 1 AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, sleep_kind) = 0) OR
  (type = 'note'        AND notes IS NOT NULL AND ended_at IS NULL
      AND num_nonnulls(amount_ml, milk_kind, diaper_kind, sleep_kind, weight_g, height_mm, head_mm) = 0)
);
ALTER TABLE events DROP COLUMN dose, DROP COLUMN name, DROP COLUMN temperature_c10, DROP COLUMN breast_side;
