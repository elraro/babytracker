package eu.elraro.babytracker.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.BreastSide
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.ui.common.ErrorText
import eu.elraro.babytracker.ui.common.FormTextField
import eu.elraro.babytracker.ui.common.Formatters
import eu.elraro.babytracker.ui.common.durationText
import java.time.Duration

/** The name of a medicine, food, milestone or vaccine, with the ones used before; a dose for medicines. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NameFields(
    state: EditorState,
    onChange: ((EditorState) -> EditorState) -> Unit,
) {
    FormTextField(
        value = state.name,
        onValueChange = { value -> onChange { it.withName(value) } },
        label = state.type.nameLabel,
        error = if (state.nameMissing) R.string.error_required else null,
        capitalization = KeyboardCapitalization.Sentences,
        imeAction = if (state.type == EventType.MEDICATION) ImeAction.Next else ImeAction.Done,
    )
    if (state.suggestions.isNotEmpty() && state.isNew) {
        Text(stringResource(R.string.names_recent), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.suggestions.forEach { name ->
                SuggestionChip(
                    onClick = { onChange { it.withName(name) } },
                    label = { Text(name) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
    if (state.type == EventType.MEDICATION) {
        FormTextField(
            value = state.dose,
            onValueChange = { value -> onChange { it.withDose(value) } },
            label = R.string.field_dose,
            imeAction = ImeAction.Done,
        )
    }
}

@Composable
internal fun TemperatureField(
    state: EditorState,
    onChange: ((EditorState) -> EditorState) -> Unit,
) {
    FormTextField(
        value = state.temperature,
        onValueChange = { value -> onChange { it.withTemperature(value) } },
        label = R.string.field_temperature,
        isError = state.temperatureInvalid,
        keyboardType = KeyboardType.Decimal,
        imeAction = ImeAction.Done,
    )
    if (state.temperatureInvalid) ErrorText(R.string.error_temperature)
}

/** The timeline text of a breastfeed, medicine, temperature, food, milestone or vaccine. */
@Composable
internal fun recordText(
    event: Event,
    formatters: Formatters,
    firstFood: Boolean,
): String {
    val name = event.name.orEmpty()
    return when (event.type) {
        EventType.BREASTFEED -> {
            val side = stringResource((event.breastSide ?: BreastSide.BOTH).rowLabel)
            val end = event.endedAt
            val length =
                if (end == null) {
                    stringResource(R.string.breastfeed_ongoing)
                } else {
                    durationText(Duration.between(event.startedAt, end))
                }
            stringResource(R.string.value_two_parts, side, length)
        }
        EventType.MEDICATION -> event.dose?.let { stringResource(R.string.value_two_parts, name, it) } ?: name
        EventType.TEMPERATURE ->
            stringResource(R.string.value_temperature, formatters.tenths(event.temperatureC10 ?: 0))
        EventType.FOOD -> if (firstFood) stringResource(R.string.row_food_first, name) else name
        EventType.MILESTONE -> stringResource(R.string.row_milestone_value, name)
        EventType.VACCINE -> stringResource(R.string.row_vaccine_value, name)
        else -> stringResource(event.type.title)
    }
}
