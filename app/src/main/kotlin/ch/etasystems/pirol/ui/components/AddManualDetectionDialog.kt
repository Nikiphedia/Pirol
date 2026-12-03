package ch.etasystems.pirol.ui.components

import ch.etasystems.pirol.ui.help.helpTopic
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import ch.etasystems.pirol.data.AppPreferences
import ch.etasystems.pirol.data.RecentSpecies
import ch.etasystems.pirol.ml.SpeciesNameResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ch.etasystems.pirol.ml.AtlasCode
import ch.etasystems.pirol.location.LocationProvider
import org.koin.compose.koinInject
import ch.etasystems.pirol.R
import androidx.compose.ui.res.stringResource

private const val MAX_MANUAL_COUNT = 999_999
private const val MAX_MANUAL_NOTE_LENGTH = 500

/**
 * Dialog zum manuellen Hinzufuegen einer Art zur Detektions-Liste (T72).
 *
 * - Art-Autocomplete: Tippen → Dropdown mit Vorschlaegen aus SpeciesNameResolver
 * - Stueckzahl-Spinner
 * - Atlascode-Dropdown
 * - Bemerkung-Freitext
 * - GPS-Felder (pre-filled aus aktueller Position, optional editierbar)
 *
 * @param onSearchSpecies Suche nach Arten (Query → List<Pair<scientificName, commonName>>)
 * @param atlasCodes Verfuegbare Atlas-Codes
 * @param currentLat Aktuelle GPS-Breite (pre-fill, nullable)
 * @param currentLon Aktuelle GPS-Laenge (pre-fill, nullable)
 * @param onAdd Callback: (speciesKey, count, atlasCode, note, lat, lon)
 * @param onDismiss Dialog schliessen
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddManualDetectionDialog(
    onSearchSpecies: (String) -> List<Pair<String, String>>,
    atlasCodes: List<AtlasCode>,
    currentLat: Double?,
    currentLon: Double?,
    onAdd: (speciesKey: String, count: Int, atlasCode: String?, note: String?, lat: Double?, lon: Double?) -> Unit,
    onDismiss: () -> Unit,
    /** T203: Karten-Knopf anzeigen (Analyse) */
    allowMapPick: Boolean = false,
    /** T203: Hinweis, welche Zeit uebernommen wird (z.B. "12:34 +/-10 s"), null = nichts */
    timeHint: String? = null
) {
    // Art-Auswahl
    var speciesQuery by remember { mutableStateOf("") }
    var selectedSpecies by remember { mutableStateOf<Pair<String, String>?>(null) }  // (scientificName, commonName)
    var speciesSuggestions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var speciesDropdownExpanded by remember { mutableStateOf(false) }
    val prefs: AppPreferences = koinInject()
    val resolver: SpeciesNameResolver = koinInject()
    val recent = remember { prefs.recentManualSpecies }

    // T324: Suche entprellt und ausserhalb des Main-Threads, Eingabe bleibt fluessig
    LaunchedEffect(speciesQuery) {
        if (speciesQuery.length < 2) { speciesSuggestions = emptyList(); return@LaunchedEffect }
        delay(150)
        speciesSuggestions = withContext(Dispatchers.Default) { onSearchSpecies(speciesQuery) }
    }

    // Stueckzahl
    var count by remember { mutableIntStateOf(1) }

    // Atlascode
    var selectedCode by remember { mutableStateOf<String?>(null) }
    var atlasDropdownExpanded by remember { mutableStateOf(false) }

    // Bemerkung
    var note by remember { mutableStateOf("") }

    // GPS
    var latText by remember { mutableStateOf(currentLat?.toString() ?: "") }
    var lonText by remember { mutableStateOf(currentLon?.toString() ?: "") }

    // T203: Kartenwahl
    var showMapPicker by remember { mutableStateOf(false) }
    val gpsState = if (allowMapPick) koinInject<LocationProvider>().location.collectAsState() else null
    val gps = gpsState?.value

    val canSave = selectedSpecies != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_art_manuell_hinzufuegen)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {

                // 1. Art-Autocomplete
                Column {
                    Text(stringResource(R.string.ui_art), style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    // T324: ExposedDropdownMenuBox, das Textfeld behaelt den Fokus beim Tippen
                    ExposedDropdownMenuBox(
                        expanded = speciesDropdownExpanded && speciesSuggestions.isNotEmpty(),
                        onExpandedChange = { }
                    ) {
                        OutlinedTextField(
                            value = if (selectedSpecies != null)
                                "${selectedSpecies!!.second} (${selectedSpecies!!.first})"
                            else speciesQuery,
                            onValueChange = { input ->
                                selectedSpecies = null
                                speciesQuery = input
                                speciesDropdownExpanded = input.length >= 2
                            },
                            label = { Text(stringResource(R.string.ui_art_suchen_de_oder_wissenschaftlich)) },
                            singleLine = true,
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryEditable)
                                .fillMaxWidth()
                                .helpTopic(R.string.help_manual_species, "4")
                        )
                        ExposedDropdownMenu(
                            expanded = speciesDropdownExpanded && speciesSuggestions.isNotEmpty(),
                            onDismissRequest = { speciesDropdownExpanded = false },
                            modifier = Modifier.heightIn(max = 200.dp)
                        ) {
                            speciesSuggestions.forEach { (sciName, commonName) ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(text = commonName, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                text = sciName,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        selectedSpecies = sciName to commonName
                                        speciesQuery = ""
                                        speciesSuggestions = emptyList()
                                        speciesDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    // T324: letzte 10 Arten, solange nichts getippt/gewaehlt ist
                    if (selectedSpecies == null && speciesQuery.isEmpty() && recent.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(modifier = Modifier.helpTopic(R.string.help_manual_recent, "4")) {
                            Text(
                                stringResource(R.string.ui_zuletzt),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(
                                modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())
                            ) {
                                recent.forEach { sci ->
                                    val shown = resolver.displayName(sci)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clickable { selectedSpecies = sci to resolver.commonName(sci) }
                                            .padding(horizontal = 4.dp),
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(shown, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            sci,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Stueckzahl-Spinner
                Column {
                    Text(stringResource(R.string.ui_stueckzahl), style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Start
                    ) {
                        IconButton(
                            onClick = { if (count > 1) count-- },
                            modifier = Modifier.helpTopic(R.string.help_manual_count, "4").size(40.dp)
                        ) {
                            Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.ui_weniger))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = count.toString(),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(
                            onClick = { if (count < MAX_MANUAL_COUNT) count++ },
                            modifier = Modifier.helpTopic(R.string.help_manual_count, "4").size(40.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.ui_mehr))
                        }
                    }
                }

                // 3. Atlascode-Dropdown
                Column {
                    Text(stringResource(R.string.ui_atlascode), style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    ExposedDropdownMenuBox(
                        expanded = atlasDropdownExpanded,
                        onExpandedChange = { atlasDropdownExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = selectedCode?.let { code ->
                                atlasCodes.find { it.code == code }
                                    ?.let { "${it.code} — ${it.label_de}" }
                                    ?: code
                            } ?: stringResource(R.string.ui_keiner),
                            onValueChange = {},
                            readOnly = true,
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(atlasDropdownExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .helpTopic(R.string.help_manual_atlas, "4")
                        )
                        ExposedDropdownMenu(
                            expanded = atlasDropdownExpanded,
                            onDismissRequest = { atlasDropdownExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.ui_keiner)) },
                                onClick = {
                                    selectedCode = null
                                    atlasDropdownExpanded = false
                                }
                            )
                            atlasCodes.forEach { atlasCode ->
                                DropdownMenuItem(
                                    text = { Text("${atlasCode.code} — ${atlasCode.label_de}") },
                                    onClick = {
                                        selectedCode = atlasCode.code
                                        atlasDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }

                // 4. Bemerkung
                OutlinedTextField(
                    value = note,
                    onValueChange = { if (it.length <= MAX_MANUAL_NOTE_LENGTH) note = it },
                    label = { Text(stringResource(R.string.ui_bemerkung)) },
                    maxLines = 3,
                    supportingText = { Text("${note.length}/$MAX_MANUAL_NOTE_LENGTH") },
                    modifier = Modifier.fillMaxWidth().helpTopic(R.string.help_manual_note, "4")
                )

                // 5. GPS-Felder (optional)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = latText,
                        onValueChange = { latText = it },
                        label = { Text(stringResource(R.string.ui_lat)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).helpTopic(R.string.help_manual_coords, "4")
                    )
                    OutlinedTextField(
                        value = lonText,
                        onValueChange = { lonText = it },
                        label = { Text(stringResource(R.string.ui_lon)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).helpTopic(R.string.help_manual_coords, "4")
                    )
                }
                if (allowMapPick) {
                    OutlinedButton(
                        onClick = { showMapPicker = true },
                        modifier = Modifier.fillMaxWidth().helpTopic(R.string.help_manual_map, "4").heightIn(min = 48.dp)
                    ) { Text(stringResource(R.string.ui_auf_karte_waehlen)) }
                }
                // 6. T203: Zeit aus Abspielposition
                if (timeHint != null) {
                    Text(
                        text = stringResource(R.string.ui_zeit_aus_abspielposition, timeHint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val sp = selectedSpecies ?: return@TextButton
                    val lat = latText.toDoubleOrNull()
                    val lon = lonText.toDoubleOrNull()
                    prefs.recentManualSpecies = RecentSpecies.update(prefs.recentManualSpecies, sp.first)
                    onAdd(sp.first, count, selectedCode, note.ifEmpty { null }, lat, lon)
                },
                enabled = canSave,
                modifier = Modifier.helpTopic(R.string.help_manual_add, "4")
            ) { Text(stringResource(R.string.ui_hinzufuegen)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.helpTopic(R.string.help_dialog_cancel, "4")) { Text(stringResource(R.string.common_cancel)) }
        }
    )

    if (showMapPicker) {
        // Start: gesetzte Koordinate, sonst Session-Koordinate, sonst GPS, sonst Schweiz
        val lat0 = latText.toDoubleOrNull() ?: currentLat ?: gps?.latitude
        val lon0 = lonText.toDoubleOrNull() ?: currentLon ?: gps?.longitude
        MapPointPicker(
            startLat = lat0 ?: 46.8,
            startLon = lon0 ?: 8.2,
            startZoom = if (lat0 != null && lon0 != null) 16.0 else 7.0,
            onPick = { lat, lon ->
                latText = String.format(java.util.Locale.US, "%.6f", lat)
                lonText = String.format(java.util.Locale.US, "%.6f", lon)
                showMapPicker = false
            },
            onDismiss = { showMapPicker = false }
        )
    }
}
