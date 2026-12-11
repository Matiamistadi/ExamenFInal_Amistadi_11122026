package ar.edu.dai.robotmonitor.domain

/** Modelo de dominio de un robot. La UI no conoce Room ni los DTO de Retrofit. */
data class Robot(
    val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
) {
    /** Crítico: estado ERROR o batería estrictamente inferior a 20 (20 NO es crítico). */
    val isCritical: Boolean get() = status == STATUS_ERROR || battery < CRITICAL_BATTERY

    companion object {
        const val STATUS_ERROR = "ERROR"
        const val STATUS_IDLE = "IDLE"
        const val CRITICAL_BATTERY = 20
    }
}

enum class RobotFilter { ALL, CRITICAL }

/** Función pura: se recalcula con combine() al cambiar el filtro, la búsqueda o la flota. */
fun List<Robot>.applyFilter(filter: RobotFilter, query: String): List<Robot> {
    val q = query.trim()
    return filter { robot ->
        (filter == RobotFilter.ALL || robot.isCritical) &&
            (q.isEmpty() || robot.name.contains(q, ignoreCase = true) || robot.id.contains(q, ignoreCase = true))
    }
}
