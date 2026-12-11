package ar.edu.dai.robotmonitor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ar.edu.dai.robotmonitor.domain.Robot
import ar.edu.dai.robotmonitor.domain.RobotFilter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Punto de entrada: solo observa el StateFlow del ViewModel y le envía acciones. */
@Composable
fun RobotScreen(viewModel: RobotViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    RobotContent(
        state = state,
        search = search,
        onSearch = viewModel::setSearch,
        onFilter = viewModel::setFilter,
        onRefresh = viewModel::refresh,
        onQueryOperator = viewModel::queryOperator,
        onRequest = viewModel::requestOperation
    )
}

private fun formatTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMs))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RobotContent(
    state: UiState,
    search: String,
    onSearch: (String) -> Unit,
    onFilter: (RobotFilter) -> Unit,
    onRefresh: () -> Unit,
    onQueryOperator: () -> Unit,
    onRequest: (String) -> Unit
) {
    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Robot Operations Monitor", style = MaterialTheme.typography.headlineSmall)
                Text("DAI · Final", style = MaterialTheme.typography.labelMedium)
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Operador", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = onQueryOperator,
                            enabled = state.operator !is OperatorUi.Loading) { Text("Consultar operador") }
                        if (state.operator is OperatorUi.Loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        val text = when (val op = state.operator) {
                            OperatorUi.Idle -> "Sin consulta"
                            OperatorUi.Loading -> "Consultando operador..."
                            is OperatorUi.Done -> op.text
                            OperatorUi.Failed -> "No se pudo consultar el operador."
                        }
                        Text(text, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                OutlinedTextField(value = search, onValueChange = onSearch,
                    label = { Text("Buscar por nombre o ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = state.filter == RobotFilter.ALL,
                        onClick = { onFilter(RobotFilter.ALL) },
                        label = { Text("Todos (${state.totalCount})") })
                    FilterChip(selected = state.filter == RobotFilter.CRITICAL,
                        onClick = { onFilter(RobotFilter.CRITICAL) },
                        label = { Text("Críticos (${state.criticalCount})") })
                }
            }
            item {
                Button(onClick = onRefresh, enabled = !state.refreshing,
                    modifier = Modifier.fillMaxWidth()) { Text("Actualizar") }
                if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    state.lastSyncAt?.let { "Última sincronización exitosa: ${formatTime(it)}" }
                        ?: "Sin sincronización exitosa todavía",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (state.refreshError != null && state.fleetStatus != FleetStatus.ERROR_NO_DATA) {
                item {
                    val extra = if (state.fleetStatus == FleetStatus.CONTENT)
                        "Se muestran los últimos datos guardados."
                    else "Se conserva la última consulta exitosa."
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD))) {
                        Text("No se pudo actualizar: ${state.refreshError}. $extra",
                            Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            when (state.fleetStatus) {
                FleetStatus.LOADING_INITIAL -> item {
                    Text("Cargando flota por primera vez...", style = MaterialTheme.typography.bodyLarge)
                }
                FleetStatus.ERROR_NO_DATA -> item {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFF8D7DA))) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Error sin datos guardados", style = MaterialTheme.typography.titleSmall)
                            Text("${state.refreshError}. Usá Actualizar para reintentar.")
                        }
                    }
                }
                FleetStatus.EMPTY_CONFIRMED -> item {
                    Text("Flota vacía confirmada: el servidor informó 0 robots.",
                        style = MaterialTheme.typography.bodyLarge)
                }
                FleetStatus.CONTENT -> {
                    item { Text("Robots: ${state.robots.size} de ${state.totalCount}",
                        style = MaterialTheme.typography.titleMedium) }
                    if (state.robots.isEmpty()) item {
                        Text("Ningún robot coincide con el filtro y la búsqueda.")
                    }
                    items(state.robots, key = { it.id }) { robot ->
                        RobotCard(robot, state.requests[robot.id], onRequest = { onRequest(robot.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun RobotCard(robot: Robot, request: RequestUi?, onRequest: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${robot.id} · ${robot.name}", style = MaterialTheme.typography.titleMedium)
            Text("Sector: ${robot.sector}")
            Text("Batería: ${robot.battery}% · Estado: ${robot.status}")
            if (robot.isCritical) {
                Text("CRÍTICO", color = Color(0xFFB00020), style = MaterialTheme.typography.labelLarge)
            }
            LinearProgressIndicator(progress = { (robot.battery / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
            // Hora absoluta de la muestra; la antigüedad se calcula al accionar, no al renderizar.
            Text("Telemetría de las ${formatTime(robot.updatedAt)}", style = MaterialTheme.typography.bodySmall)
            Button(onClick = onRequest, enabled = request !is RequestUi.InProgress,
                modifier = Modifier.fillMaxWidth()) { Text("Solicitar operación") }
            if (request is RequestUi.InProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (request != null) Text(requestText(request), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun requestText(request: RequestUi): String = when (request) {
    RequestUi.InProgress -> "Solicitud en curso..."
    is RequestUi.Accepted -> "Solicitud aceptada por el gateway (no confirma ejecución): ${request.detail}"
    is RequestUi.Rejected -> "Solicitud rechazada: ${request.detail}"
    is RequestUi.Unknown -> "Resultado desconocido (falla de comunicación): ${request.reason}. No se reenvía automáticamente."
    is RequestUi.Denied -> "No se puede solicitar: ${request.reason}"
}
