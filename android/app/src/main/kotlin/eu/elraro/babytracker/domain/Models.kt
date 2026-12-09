package eu.elraro.babytracker.domain

import java.time.Instant
import java.time.LocalDate

// The wire values are the ones stored by the server (docs/DATABASE.md).

enum class EventType(
    val wire: String,
) {
    BOTTLE("bottle"),
    DIAPER("diaper"),
    SLEEP("sleep"),
    MEASUREMENT("measurement"),
    NOTE("note"),
    BREASTFEED("breastfeed"),
    MEDICATION("medication"),
    TEMPERATURE("temperature"),
    FOOD("food"),
    MILESTONE("milestone"),
    VACCINE("vaccine"),
    ;

    companion object {
        fun fromWire(value: String): EventType? = entries.firstOrNull { it.wire == value }
    }
}

enum class MilkKind(
    val wire: String,
) {
    FORMULA("formula"),
    BREAST_MILK("breast_milk"),
    MIXED("mixed"),
    ;

    companion object {
        fun fromWire(value: String?): MilkKind? = entries.firstOrNull { it.wire == value }
    }
}

enum class DiaperKind(
    val wire: String,
) {
    WET("wet"),
    DIRTY("dirty"),
    BOTH("both"),
    ;

    companion object {
        fun fromWire(value: String?): DiaperKind? = entries.firstOrNull { it.wire == value }
    }
}

enum class SleepKind(
    val wire: String,
) {
    NAP("nap"),
    NIGHT("night"),
    ;

    companion object {
        fun fromWire(value: String?): SleepKind? = entries.firstOrNull { it.wire == value }
    }
}

enum class BreastSide(
    val wire: String,
) {
    LEFT("left"),
    RIGHT("right"),
    BOTH("both"),
    ;

    companion object {
        fun fromWire(value: String?): BreastSide? = entries.firstOrNull { it.wire == value }
    }
}

data class Baby(
    val id: String,
    val name: String,
    val dateOfBirth: LocalDate,
    val notes: String? = null,
    /** Only used to choose the WHO growth standard; null when not given. */
    val sex: Sex? = null,
    /** Which feeding actions Today shows; null when not given, treated as mixed. */
    val feeding: Feeding? = null,
) {
    /** Breastfeeding on the main screen: not for a formula-only baby. */
    val showsBreastfeed: Boolean get() = feeding != Feeding.FORMULA

    /** Bottles on the main screen: not for a breastfed-only baby. */
    val showsBottle: Boolean get() = feeding != Feeding.BREAST
}

/**
 * How the baby is fed. It only chooses what the main screen offers: every kind of record
 * can still be made from *More…*, and records already made are always shown.
 */
enum class Feeding(
    val wire: String,
) {
    BREAST("breast"),
    MIXED("mixed"),
    FORMULA("formula"),
    ;

    companion object {
        fun of(wire: String?): Feeding? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One recorded event. Which optional fields are set depends on [type]; durations are
 * never stored, they are `endedAt - startedAt`.
 */
data class Event(
    val id: String,
    val babyId: String,
    val type: EventType,
    val startedAt: Instant,
    val endedAt: Instant? = null,
    /** IANA zone of the device that recorded the event. */
    val timezone: String,
    val amountMl: Int? = null,
    val milkKind: MilkKind? = null,
    val diaperKind: DiaperKind? = null,
    val sleepKind: SleepKind? = null,
    val weightG: Int? = null,
    val heightMm: Int? = null,
    val headMm: Int? = null,
    val notes: String? = null,
    /** Server version this copy is based on; 0 until the server has seen the event. */
    val version: Int = 0,
    val breastSide: BreastSide? = null,
    /** Tenths of a degree Celsius: 375 = 37.5 °C. */
    val temperatureC10: Int? = null,
    /** What was given, eaten, reached or administered (medication, food, milestone, vaccine). */
    val name: String? = null,
    /** Medication only, optional ("2 drops"). */
    val dose: String? = null,
) {
    val isOpenSleep: Boolean get() = type == EventType.SLEEP && endedAt == null

    val isOpenBreastfeed: Boolean get() = type == EventType.BREASTFEED && endedAt == null
}

/** Why an event cannot be saved. Mirrors the server's validation (docs/DATABASE.md). */
enum class EventProblem {
    END_BEFORE_START,
    AMOUNT_OUT_OF_RANGE,
    NOTES_TOO_LONG,
    MISSING_DETAILS,
    MEASUREMENT_OUT_OF_RANGE,
    TEMPERATURE_OUT_OF_RANGE,
    NAME_TOO_LONG,
}

const val MIN_AMOUNT_ML = 1
const val MAX_AMOUNT_ML = 1000
const val MAX_NOTES_LENGTH = 4000
const val MAX_NAME_LENGTH = 100

// Plausible bounds for a child, the same as the server's (docs/DATABASE.md).
val WEIGHT_RANGE_G = 200..60_000
val HEIGHT_RANGE_MM = 200..2_000
val HEAD_RANGE_MM = 100..800
val TEMPERATURE_RANGE_C10 = 300..450

/** The types that carry a [Event.name]. */
val NAMED_TYPES = setOf(EventType.MEDICATION, EventType.FOOD, EventType.MILESTONE, EventType.VACCINE)

private fun String.length() = codePointCount(0, length)

fun Event.problem(): EventProblem? =
    when {
        endedAt != null && endedAt.isBefore(startedAt) -> EventProblem.END_BEFORE_START
        notes != null && notes.length() > MAX_NOTES_LENGTH -> EventProblem.NOTES_TOO_LONG
        name != null && name.trim().length() > MAX_NAME_LENGTH -> EventProblem.NAME_TOO_LONG
        dose != null && dose.trim().length() > MAX_NAME_LENGTH -> EventProblem.NAME_TOO_LONG
        else -> detailsProblem()
    }

/** What each type requires beyond time and notes. */
private fun Event.detailsProblem(): EventProblem? =
    when (type) {
        EventType.BOTTLE ->
            when (amountMl) {
                null -> EventProblem.MISSING_DETAILS
                !in MIN_AMOUNT_ML..MAX_AMOUNT_ML -> EventProblem.AMOUNT_OUT_OF_RANGE
                else -> null
            }
        EventType.DIAPER -> EventProblem.MISSING_DETAILS.takeIf { diaperKind == null }
        EventType.SLEEP -> EventProblem.MISSING_DETAILS.takeIf { sleepKind == null }
        EventType.NOTE -> EventProblem.MISSING_DETAILS.takeIf { notes.isNullOrBlank() }
        EventType.BREASTFEED -> EventProblem.MISSING_DETAILS.takeIf { breastSide == null }
        EventType.MEDICATION, EventType.FOOD, EventType.MILESTONE, EventType.VACCINE ->
            EventProblem.MISSING_DETAILS.takeIf { name.isNullOrBlank() }
        EventType.TEMPERATURE ->
            when (temperatureC10) {
                null -> EventProblem.MISSING_DETAILS
                !in TEMPERATURE_RANGE_C10 -> EventProblem.TEMPERATURE_OUT_OF_RANGE
                else -> null
            }
        EventType.MEASUREMENT ->
            when {
                weightG == null && heightMm == null && headMm == null -> EventProblem.MISSING_DETAILS
                weightG != null && weightG !in WEIGHT_RANGE_G -> EventProblem.MEASUREMENT_OUT_OF_RANGE
                heightMm != null && heightMm !in HEIGHT_RANGE_MM -> EventProblem.MEASUREMENT_OUT_OF_RANGE
                headMm != null && headMm !in HEAD_RANGE_MM -> EventProblem.MEASUREMENT_OUT_OF_RANGE
                else -> null
            }
    }
