package ar.edu.dai.robotmonitor.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "robots")
data class RobotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
)

/**
 * Una sola fila (id = 1): instante de la última consulta HTTP EXITOSA.
 * Permite distinguir "flota vacía confirmada" (hay sync y 0 robots) de
 * "nunca se consultó con éxito" (no hay sync).
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = 1,
    val lastSuccessAt: Long
)

@Dao
interface RobotDao {
    @Query("SELECT * FROM robots ORDER BY id")
    fun observarTodos(): Flow<List<RobotEntity>>

    @Query("DELETE FROM robots")
    suspend fun eliminarTodos()

    // ABORT se mantiene: el repositorio deduplica ids antes de insertar, así un id repetido
    // en la respuesta no hace fallar (y revertir) el reemplazo completo.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertarTodos(robots: List<RobotEntity>)
}

@Dao
interface SyncDao {
    @Query("SELECT lastSuccessAt FROM sync_state WHERE id = 1")
    fun observarUltimaSync(): Flow<Long?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardar(state: SyncStateEntity)
}

@Database(entities = [RobotEntity::class, SyncStateEntity::class], version = 2, exportSchema = false)
abstract class RobotDatabase : RoomDatabase() {
    abstract fun robotDao(): RobotDao
    abstract fun syncDao(): SyncDao

    companion object {
        // La v1 (base del examen) no tenía sync_state; se migra sin perder la flota guardada.
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `sync_state` (`id` INTEGER NOT NULL, `lastSuccessAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            }
        }

        @Volatile private var instance: RobotDatabase? = null
        fun get(context: Context): RobotDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                RobotDatabase::class.java, "robots.db")
                .addMigrations(MIGRATION_1_2)
                .build().also { instance = it }
        }
    }
}
