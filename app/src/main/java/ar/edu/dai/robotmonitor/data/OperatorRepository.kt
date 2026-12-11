package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.mock.OperatorSource
import ar.edu.dai.robotmonitor.remote.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Consulta auxiliar del directorio de operadores; el acceso a MockSettings queda aquí, fuera de Compose. */
class OperatorRepository(private val client: ApiClient) {
    suspend fun consultar(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val publico = client.operatorSource() == OperatorSource.PUBLIC
            val origen = if (publico) "HTTPS público" else "Mock local"
            val api = if (publico) client.publicOperator else client.mockOperator
            val ficha = api.consultarOperador()
            Result.success("$origen: ${ficha.name} (${ficha.username})")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
