package ch.etasystems.pirol.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ch.etasystems.pirol.R
import ch.etasystems.pirol.ml.SpeciesSortMode

/** T315: Sortierknopf (48 dp) mit Dropdown, Haken beim aktiven Modus. */
@Composable
fun SpeciesSortButton(
    mode: SpeciesSortMode,
    onSelect: (SpeciesSortMode) -> Unit,
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier.size(48.dp)) {
        Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.species_sort))
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (m in SpeciesSortMode.entries) {
                DropdownMenuItem(
                    text = { Text(stringResource(labelRes(m))) },
                    leadingIcon = {
                        if (m == mode) Icon(Icons.Filled.Check, contentDescription = null)
                    },
                    onClick = { open = false; onSelect(m) }
                )
            }
        }
    }
}

private fun labelRes(m: SpeciesSortMode): Int = when (m) {
    SpeciesSortMode.TIME -> R.string.species_sort_time
    SpeciesSortMode.ALPHA -> R.string.species_sort_alpha
    SpeciesSortMode.SYSTEMATIC -> R.string.species_sort_systematic
    SpeciesSortMode.COUNT -> R.string.species_sort_count
}
