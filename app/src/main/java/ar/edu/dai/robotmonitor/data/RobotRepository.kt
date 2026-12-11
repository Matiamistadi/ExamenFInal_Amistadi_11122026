package ar.edu.dai.robotmonitor.data

import androidx.room.withTransaction
import ar.edu.dai.robotmonitor.domain.Robot
import ar.edu.dai.robotmonitor.local.RobotDatabase
import ar.edu.dai.robotmonitor.local.RobotEntity
import ar.edu.dai.robotmonitor.local.SyncStateEntity
import ar.edu.dai.robotmonitor.remote.RobotApi
import ar.edu.dai.robotmonitor.remote.RobotDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException

sealed class RefreshResult {
    object Success : RefreshResult()
    class Failure(val message: String) : RefreshResult()
}

/** Resultado de una solicitud operativa. Aceptar NO implica que se haya ejecutado. */
sealed class OperationResult {
    class Accepted(val detail: String) : OperationResult()
    class Rejected(val detail: String) : OperationResult()
    /** Falla de comunicación: se ignora si el gateway llegó a procesarla. */
    class Unknown(val reason: String) : OperationResult()
}

class RobotRepository(
    private val db: RobotDatabase,
    private val api: RobotApi,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val robotDao = db.robotDao()
    private val syncDao = db.syncDao()

    /** Room es la fuente local observable. */
    val robots: Flow<List<Robot>> = robotDao.observarTodos().map { list -> list.map { it.toDomain() } }

    /** Instante de la última consulta exitosa, o null si nunca hubo una. */
    val lastSync: Flow<Long?> = syncDao.observarUltimaSync()

    suspend fun refresh(): RefreshResult = withContext(Dispatchers.IO) {
        val dtos = try {
            api.obtenerRobots()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Un error de comunicación NO toca Room: se conserva la última información válida.
            return@withContext RefreshResult.Failure(describe(e))
        }
        try {
            // Ids duplicados: gana el último; evita violar la PK con OnConflict.ABORT.
            val entities = dtos.map { it.toEntity() }.associateBy { it.id }.values.toList()
            // Borrar + insertar + marcar sincronización: una única transacción atómica.
            db.withTransaction {
                robotDao.eliminarTodos()
                if (entities.isNotEmpty()) robotDao.insertarTodos(entities)
                syncDao.guardar(SyncStateEntity(lastSuccessAt = clock()))
            }
            RefreshResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RefreshResult.Failure("No se pudo guardar la flota: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    suspend fun requestOperation(id: String): OperationResult = withContext(Dispatchers.IO) {
        try {
            val reply = api.solicitarOperacion(id)
            if (reply.accepted) OperationResult.Accepted(reply.detail) else OperationResult.Rejected(reply.detail)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Timeout, HTTP no 2xx, JSON inválido, etc.: no sabemos si el gateway la procesó.
            OperationResult.Unknown(describe(e))
        }
    }

    private fun describe(e: Exception): String = when (e) {
        is HttpException -> "Error HTTP ${e.code()}"
        is IOException -> "Sin comunicación: ${e.message ?: e.javaClass.simpleName}"
        else -> "Respuesta inválida: ${e.message ?: e.javaClass.simpleName}"
    }

    private fun RobotDto.toEntity() = RobotEntity(id, name, sector, battery, status, updatedAt)
    private fun RobotEntity.toDomain() = Robot(id, name, sector, battery, status, updatedAt)
}
