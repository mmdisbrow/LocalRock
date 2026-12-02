package com.kodraliu.localrock.ui.routines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kodraliu.localrock.shared.model.Scene
import com.kodraliu.localrock.shared.vacuum.RoutineArea
import com.kodraliu.localrock.shared.vacuum.RoutineCleanMode
import com.kodraliu.localrock.shared.vacuum.RoutineModes
import com.kodraliu.localrock.shared.vacuum.RoutineSettings
import com.kodraliu.localrock.shared.vacuum.RoutineStep
import com.kodraliu.localrock.shared.vacuum.cleanMode
import com.kodraliu.localrock.shared.vacuum.map.ParsedMapRoom
import com.kodraliu.localrock.shared.vacuum.parseRoutine
import com.kodraliu.localrock.shared.vacuum.routineStepsProblem
import com.kodraliu.localrock.ui.adaptive.CenteredContent
import com.kodraliu.localrock.ui.vacuum.ModeOptionSelector
import com.kodraliu.localrock.ui.vacuum.RoutinesState
import com.kodraliu.localrock.ui.vacuum.VacuumViewModel

/**
 * Creates a routine, or edits the saved one with [sceneId]. A routine with a step LocalRock does not
 * write (a zone, per-room settings) can only be renamed or deleted here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutineEditorScreen(
    viewModel: VacuumViewModel,
    sceneId: Long?,
    onBack: () -> Unit,
) {
    // Taken once: the list reloads after a save, and the screen must not change on its way out.
    val scene = remember(sceneId) {
        sceneId?.let { id -> (viewModel.routines.value as? RoutinesState.Loaded)?.routines?.find { it.id == id } }
    }
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (sceneId == null) "New routine" else "Edit routine") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (scene != null) {
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete routine") }
                    }
                },
            )
        },
    ) { padding ->
        CenteredContent(Modifier.padding(padding)) {
            if (sceneId != null && scene == null) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text("This routine is not loaded. Go back and open it from the routines list again.")
                }
            } else {
                RoutineEditor(viewModel, scene, onBack)
            }
        }
    }

    if (confirmDelete && scene != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${scene.name}\"?") },
            text = { Text("The routine is removed from your server.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteRoutine(scene, onBack)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RoutineEditor(viewModel: VacuumViewModel, scene: Scene?, onBack: () -> Unit) {
    val busy by viewModel.busy.collectAsState()
    val modes by viewModel.routineModes.collectAsState()
    val rooms by viewModel.repository.rooms.collectAsState()
    val saved = remember(scene) { scene?.let { parseRoutine(it.param) } }
    val stepsEditable = scene == null || saved != null
    var name by remember(scene) { mutableStateOf(scene?.name.orEmpty()) }
    var steps by remember(scene) {
        mutableStateOf(saved?.steps ?: listOf(RoutineStep(RoutineArea.WholeHome, modes.defaultSettings)))
    }
    val problem = if (stepsEditable) routineStepsProblem(steps) else null

    fun replace(index: Int, step: RoutineStep) {
        steps = steps.toMutableList().apply { set(index, step) }
    }
    fun move(from: Int, to: Int) {
        steps = steps.toMutableList().apply { add(to, removeAt(from)) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (stepsEditable) {
            steps.forEachIndexed { index, step ->
                StepCard(
                    index = index,
                    step = step,
                    isLast = index == steps.lastIndex,
                    modes = modes,
                    rooms = rooms,
                    enabled = !busy,
                    onChange = { replace(index, it) },
                    onMove = { to -> move(index, to) },
                    onRemove = { steps = steps.filterIndexed { i, _ -> i != index } },
                    onLoadMap = { viewModel.refreshMap() },
                )
            }
            OutlinedButton(
                onClick = { steps = steps + RoutineStep(RoutineArea.WholeHome, modes.defaultSettings) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Add step")
            }
            Text(
                "Steps run one after another. Every room in a step gets the step's settings; settings per room need a newer server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                "This routine has a zone or per-room settings, which LocalRock can't edit yet. You can rename it, run it or delete it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                when {
                    stepsEditable -> viewModel.saveRoutine(scene, name, steps, onBack)
                    scene != null -> viewModel.renameRoutine(scene, name, onBack)
                }
            },
            enabled = !busy && name.isNotBlank() && problem == null,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            Text("Save")
        }
    }
}

@Composable
private fun StepCard(
    index: Int,
    step: RoutineStep,
    isLast: Boolean,
    modes: RoutineModes,
    rooms: List<ParsedMapRoom>,
    enabled: Boolean,
    onChange: (RoutineStep) -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    onLoadMap: () -> Unit,
) {
    val settings = step.settings
    val mode = settings.cleanMode()
    val vacuumThenMop = settings.vacuumThenMop
    fun changeSettings(transform: (RoutineSettings) -> RoutineSettings) =
        onChange(step.copy(settings = transform(settings)))

    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Step ${index + 1}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { onMove(index - 1) }, enabled = enabled && index > 0) {
                    Icon(Icons.Default.KeyboardArrowUp, "Move step ${index + 1} up")
                }
                IconButton(onClick = { onMove(index + 1) }, enabled = enabled && !isLast) {
                    Icon(Icons.Default.KeyboardArrowDown, "Move step ${index + 1} down")
                }
                IconButton(onClick = onRemove, enabled = enabled) {
                    Icon(Icons.Default.Close, "Remove step ${index + 1}")
                }
            }

            val area = step.area
            ModeOptionSelector(
                label = "Where",
                options = listOf("Whole home", "Rooms"),
                selectedIndex = if (area is RoutineArea.Rooms) 1 else 0,
                enabled = enabled,
            ) { choice ->
                val next = if (choice == 1) area as? RoutineArea.Rooms ?: RoutineArea.Rooms(emptyList()) else RoutineArea.WholeHome
                onChange(step.copy(area = next))
            }
            if (area is RoutineArea.Rooms) {
                RoomPicker(area.segments, rooms, enabled, onLoadMap) { onChange(step.copy(area = RoutineArea.Rooms(it))) }
            }

            ModeOptionSelector(
                label = "Mode",
                options = modes.cleanModes.map { it.label },
                selectedIndex = modes.cleanModes.indexOf(mode),
                enabled = enabled,
            ) { choice -> changeSettings { modes.withCleanMode(it, modes.cleanModes[choice]) } }

            if (mode != RoutineCleanMode.MOP) {
                ModeOptionSelector(
                    label = "Suction",
                    options = modes.fanPowers.map { it.label },
                    selectedIndex = modes.fanPowers.indexOfFirst { it.value == settings.fanPower },
                    enabled = enabled,
                ) { choice -> changeSettings { it.copy(fanPower = modes.fanPowers[choice].value) } }
            }
            if (mode != RoutineCleanMode.VACUUM) {
                ModeOptionSelector(
                    label = "Water",
                    options = modes.waterModes.map { it.label },
                    selectedIndex = modes.waterModes.indexOfFirst { it.value == settings.waterBoxMode },
                    enabled = enabled,
                ) { choice -> changeSettings { it.copy(waterBoxMode = modes.waterModes[choice].value) } }
                val routes = modes.routes(vacuumThenMop)
                ModeOptionSelector(
                    label = "Route",
                    options = routes.map { it.label },
                    selectedIndex = routes.indexOfFirst { it.value == settings.mopMode },
                    enabled = enabled,
                ) { choice -> changeSettings { it.copy(mopMode = routes[choice].value) } }
            }
            val repeats = modes.repeats(vacuumThenMop)
            if (repeats.size > 1) {
                ModeOptionSelector(
                    label = "Passes",
                    options = repeats.map { "×$it" },
                    selectedIndex = repeats.indexOf(settings.repeat),
                    enabled = enabled,
                ) { choice -> changeSettings { it.copy(repeat = repeats[choice]) } }
            }
        }
    }
}

/** Rooms are cleaned in the order they are tapped; a room no longer on the map can still be removed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoomPicker(
    selected: List<Int>,
    rooms: List<ParsedMapRoom>,
    enabled: Boolean,
    onLoadMap: () -> Unit,
    onChange: (List<Int>) -> Unit,
) {
    val names = rooms.associate { it.id to it.name }
    val choices = rooms.map { it.id } + selected.filter { it !in names }
    if (choices.isEmpty()) {
        Text("Load the map to pick rooms.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onLoadMap, enabled = enabled) { Text("Load map") }
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { id ->
            val order = selected.indexOf(id).takeIf { it >= 0 }?.plus(1)
            FilterChip(
                selected = order != null,
                onClick = { onChange(if (order != null) selected - id else selected + id) },
                enabled = enabled,
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (order != null) {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("$order", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
                                }
                            }
                        }
                        Text(names[id] ?: "Room $id")
                    }
                },
            )
        }
    }
}
