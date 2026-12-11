package ar.edu.dai.robotmonitor.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ar.edu.dai.robotmonitor.data.OperationResult
import ar.edu.dai.robotmonitor.data.OperatorRepository
import ar.edu.dai.robotmonitor.data.RefreshResult
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.domain.Denial
import ar.edu.dai.robotmonitor.domain.OperationRules
import ar.edu.dai.robotmonitor.domain.Robot
import ar.edu.dai.robotmonitor.domain.RobotFilter
import ar.edu.dai.robotmonitor.domain.applyFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Estados mutuamente excluyentes de la flota. */
enum class FleetStatus {
    /** Nunca hubo una consulta exitosa y la primera sigue en curso. */
    LOADING_INITIAL,
    /** Hubo una consulta exitosa y devolvió 0 robots (HTTP 200 con lista vacía). */
    EMPTY_CONFIRMED,
    /** Sin datos guardados y la consulta falló. */
    ERROR_NO_DATA,
    /** Hay datos guardados (con aviso si la última consulta falló). */
    CONTENT
}

/** Estado de la solicitud operativa de UN robot. */
sealed class RequestUi {
    object InProgress : RequestUi()
    class Accepted(val detail: String) : RequestUi()
    class Rejected(val detail: String) : RequestUi()
    class Unknown(val reason: String) : RequestUi()
    /** Bloqueada por validación local: nunca llegó a enviarse. */
    class Denied(val reason: String) : RequestUi()
}

sealed class OperatorUi {
    object Idle : OperatorUi()
    object Loading : OperatorUi()
    class Done(val text: String) : OperatorUi()
    object Failed : OperatorUi()
}

data class UiState(
    val fleetStatus: FleetStatus = FleetStatus.LOADING_INITIAL,
    val robots: List<Robot> = emptyList(),      // ya filtrados
    val totalCount: Int = 0,
    val criticalCount: Int = 0,
    val filter: RobotFilter = RobotFilter.ALL,
    val refreshing: Boolean = false,
    val refreshError: String? = null,
    val lastSyncAt: Long? = null,
    val requests: Map<String, RequestUi> = emptyMap(),
    val operator: OperatorUi = OperatorUi.Idle
)

class RobotViewModel(
    private val repository: RobotRepository,
    private val operators: OperatorRepository,
    private val clock: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {

    /** Parte del estado que no sale de Room. Vive en el ViewModel: sobrevive a rotación y segundo plano. */
    private data class Transient(
        val refreshing: Boolean = false,
        val refreshError: String? = null,
        val requests: Map<String, RequestUi> = emptyMap(),
        val operator: OperatorUi = OperatorUi.Idle
    )

    private val filter = MutableStateFlow(RobotFilter.ALL)
    private val _search = MutableStateFlow("")
    /** Texto de búsqueda, expuesto aparte para que el TextField no dependa del combine. */
    val search: StateFlow<String> = _search.asStateFlow()
    private val transient = MutableStateFlow(Transient())

    private val refreshGuard = AtomicBoolean(false)
    private val operatorGuard = AtomicBoolean(false)
    /** Guardia atómica por robot contra doble toque: add() es check-and-set. */
    private val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Última flota emitida por Room; la validación de acciones la lee al procesarlas. */
    @Volatile private var latestFleet: List<Robot> = emptyList()

    val uiState: StateFlow<UiState> = combine(
        repository.robots.onEach { latestFleet = it },
        repository.lastSync,
        filter,
        _search,
        transient
    ) { all, lastSync, selected, query, t ->
        val status = when {
            all.isNotEmpty() -> FleetStatus.CONTENT
            lastSync != null -> FleetStatus.EMPTY_CONFIRMED
            t.refreshError != null -> FleetStatus.ERROR_NO_DATA
            else -> FleetStatus.LOADING_INITIAL
        }
        UiState(
            fleetStatus = status,
            robots = all.applyFilter(selected, query),
            totalCount = all.size,
            criticalCount = all.count { it.isCritical },
            filter = selected,
            refreshing = t.refreshing,
            refreshError = t.refreshError,
            lastSyncAt = lastSync,
            requests = t.requests,
            operator = t.operator
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    init {
        // Carga inicial: una única vez por ViewModel (no por recomposición ni por rotación).
        refresh()
    }

    fun setFilter(value: RobotFilter) { filter.value = value }
    fun setSearch(value: String) { _search.value = value }

    /** Actualización manual (y carga inicial). Ignora toques mientras hay una en curso. */
    fun refresh() {
        if (!refreshGuard.compareAndSet(false, true)) return
        transient.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                when (val result = repository.refresh()) {
                    is RefreshResult.Success -> transient.update { it.copy(refreshError = null) }
                    is RefreshResult.Failure -> transient.update { it.copy(refreshError = result.message) }
                }
            } finally {
                transient.update { it.copy(refreshing = false) }
                refreshGuard.set(false)
            }
        }
    }

    fun queryOperator() {
        if (!operatorGuard.compareAndSet(false, true)) return
        transient.update { it.copy(operator = OperatorUi.Loading) }
        viewModelScope.launch {
            try {
                val result = operators.consultar()
                transient.update {
                    it.copy(operator = result.fold({ text -> OperatorUi.Done(text) }, { OperatorUi.Failed }))
                }
            } finally {
                operatorGuard.set(false)
            }
        }
    }

    /**
     * Procesa la acción "solicitar operación". La validación vive acá (no solo en el botón):
     * se evalúa con el reloj de ESTE instante y con la guardia atómica ya tomada.
     * No hay reenvío automático: una solicitud solo se envía por una acción explícita.
     */
    fun requestOperation(robotId: String) {
        val acquired = inFlight.add(robotId)
        val robot = latestFleet.firstOrNull { it.id == robotId }
        val denial = OperationRules.validate(robot, clock(), requestInProgress = !acquired)
        if (denial != null) {
            if (acquired) inFlight.remove(robotId)
            // Si ya hay una en curso, el estado "en curso" sigue visible: no se pisa.
            if (denial !is Denial.InProgress) setRequest(robotId, RequestUi.Denied(denial.message))
            return
        }
        setRequest(robotId, RequestUi.InProgress)
        viewModelScope.launch {
            try {
                val outcome = when (val r = repository.requestOperation(robotId)) {
                    is OperationResult.Accepted -> RequestUi.Accepted(r.detail)
                    is OperationResult.Rejected -> RequestUi.Rejected(r.detail)
                    is OperationResult.Unknown -> RequestUi.Unknown(r.reason)
                }
                setRequest(robotId, outcome)
            } finally {
                inFlight.remove(robotId)
            }
        }
    }

    private fun setRequest(robotId: String, state: RequestUi) =
        transient.update { it.copy(requests = it.requests + (robotId to state)) }
}
