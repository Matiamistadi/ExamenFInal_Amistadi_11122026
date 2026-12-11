package ar.edu.dai.robotmonitor.domain

/** Motivos por los que no se permite iniciar una solicitud. */
sealed class Denial(val message: String) {
    object RobotUnknown : Denial("El robot ya no figura en la flota guardada.")
    class NotIdle(status: String) : Denial("Estado $status: solo se puede solicitar con estado IDLE.")
    class LowBattery(battery: Int) :
        Denial("Batería $battery%: se requiere al menos ${Robot.CRITICAL_BATTERY}%.")
    class StaleTelemetry(ageSeconds: Long) :
        Denial("Telemetría de hace ${ageSeconds}s: el máximo permitido es ${OperationRules.MAX_AGE_SECONDS}s. Actualizar la flota.")
    object InProgress : Denial("Ya hay una solicitud en curso para este robot.")
}

object OperationRules {
    const val MAX_AGE_SECONDS = 30L
    private const val MAX_AGE_MS = MAX_AGE_SECONDS * 1000L

    /**
     * Valida con el reloj del MOMENTO DE LA ACCIÓN (nowMs), nunca el del render.
     * Permitido solo si IDLE && batería >= 20 && antigüedad <= 30 s && sin solicitud en curso.
     * Devuelve null si está permitido.
     */
    fun validate(robot: Robot?, nowMs: Long, requestInProgress: Boolean): Denial? {
        if (robot == null) return Denial.RobotUnknown
        if (requestInProgress) return Denial.InProgress
        if (robot.status != Robot.STATUS_IDLE) return Denial.NotIdle(robot.status)
        if (robot.battery < Robot.CRITICAL_BATTERY) return Denial.LowBattery(robot.battery)
        val ageMs = nowMs - robot.updatedAt
        if (ageMs > MAX_AGE_MS) return Denial.StaleTelemetry(ageMs / 1000L)
        return null
    }
}
