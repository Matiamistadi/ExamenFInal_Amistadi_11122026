package ar.edu.dai.robotmonitor.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import ar.edu.dai.robotmonitor.data.OperatorRepository
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.local.RobotDatabase
import ar.edu.dai.robotmonitor.mock.MockSettings
import ar.edu.dai.robotmonitor.remote.ApiClient

/** Composition root manual (sin Hilt): se ejecuta una vez por ViewModel, fuera de Compose. */
class RobotViewModelFactory(context: Context) : ViewModelProvider.Factory {
    private val app = context.applicationContext

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(RobotViewModel::class.java)) { "ViewModel desconocido: $modelClass" }
        val client = ApiClient(MockSettings(app))
        return RobotViewModel(
            RobotRepository(RobotDatabase.get(app), client.api),
            OperatorRepository(client)
        ) as T
    }
}
