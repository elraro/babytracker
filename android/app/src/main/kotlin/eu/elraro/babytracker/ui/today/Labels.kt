package eu.elraro.babytracker.ui.today

import androidx.annotation.StringRes
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.BreastSide
import eu.elraro.babytracker.domain.DiaperKind
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.MilkKind
import eu.elraro.babytracker.domain.SleepKind

@get:StringRes
val DiaperKind.label: Int
    get() =
        when (this) {
            DiaperKind.WET -> R.string.diaper_wet
            DiaperKind.DIRTY -> R.string.diaper_dirty
            DiaperKind.BOTH -> R.string.diaper_both
        }

@get:StringRes
val SleepKind.label: Int
    get() =
        when (this) {
            SleepKind.NAP -> R.string.sleep_nap
            SleepKind.NIGHT -> R.string.sleep_night
        }

@get:StringRes
val MilkKind.label: Int
    get() =
        when (this) {
            MilkKind.FORMULA -> R.string.milk_formula
            MilkKind.BREAST_MILK -> R.string.milk_breast
            MilkKind.MIXED -> R.string.milk_mixed
        }

@get:StringRes
val BreastSide.label: Int
    get() =
        when (this) {
            BreastSide.LEFT -> R.string.breast_left
            BreastSide.RIGHT -> R.string.breast_right
            BreastSide.BOTH -> R.string.breast_both
        }

/** "Left breast": the side as the timeline and the card name it. */
@get:StringRes
val BreastSide.rowLabel: Int
    get() =
        when (this) {
            BreastSide.LEFT -> R.string.row_breast_left
            BreastSide.RIGHT -> R.string.row_breast_right
            BreastSide.BOTH -> R.string.row_breast_both
        }

/** The other side: where the next feed usually starts. */
val BreastSide.opposite: BreastSide
    get() = if (this == BreastSide.LEFT) BreastSide.RIGHT else BreastSide.LEFT

/** The heading of the form for this type. */
@get:StringRes
val EventType.title: Int
    get() =
        when (this) {
            EventType.BOTTLE -> R.string.action_add_bottle
            EventType.DIAPER -> R.string.action_add_diaper
            EventType.SLEEP -> R.string.card_sleep
            EventType.MEASUREMENT -> R.string.row_measurement
            EventType.NOTE -> R.string.row_note
            EventType.BREASTFEED -> R.string.card_breastfeed
            EventType.MEDICATION -> R.string.row_medication
            EventType.TEMPERATURE -> R.string.row_temperature
            EventType.FOOD -> R.string.row_food
            EventType.MILESTONE -> R.string.row_milestone
            EventType.VACCINE -> R.string.row_vaccine
        }

/** The label of the name field, for the types that have one. */
@get:StringRes
val EventType.nameLabel: Int
    get() =
        when (this) {
            EventType.FOOD -> R.string.field_food
            EventType.MILESTONE -> R.string.field_milestone
            EventType.VACCINE -> R.string.field_vaccine
            else -> R.string.field_medicine
        }
