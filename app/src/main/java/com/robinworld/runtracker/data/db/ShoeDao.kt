package com.robinworld.runtracker.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class ShoeWithDistance(
    @Embedded val shoe: ShoeEntity,
    val totalDistanceMeters: Double,
)

@Dao
interface ShoeDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(shoe: ShoeEntity): Long

    @Update
    suspend fun update(shoe: ShoeEntity): Int

    @Delete
    suspend fun delete(shoe: ShoeEntity)

    @Query("DELETE FROM shoes WHERE id = :shoeId")
    suspend fun deleteById(shoeId: Long)

    @Query("SELECT * FROM shoes WHERE id = :shoeId")
    suspend fun getById(shoeId: Long): ShoeEntity?

    @Query(
        "SELECT * FROM shoes " +
            "ORDER BY isRetired ASC, isDefault DESC, createdAtMs DESC, id DESC",
    )
    fun observeAll(): Flow<List<ShoeEntity>>

    @Query(
        "SELECT * FROM shoes WHERE isRetired = 0 " +
            "ORDER BY isDefault DESC, createdAtMs DESC, id DESC",
    )
    fun observeActive(): Flow<List<ShoeEntity>>

    @Query(
        "SELECT * FROM shoes WHERE isDefault = 1 AND isRetired = 0 " +
            "ORDER BY createdAtMs DESC, id DESC LIMIT 1",
    )
    suspend fun getDefaultShoe(): ShoeEntity?

    @Query("UPDATE shoes SET isDefault = CASE WHEN id = :shoeId THEN 1 ELSE 0 END")
    suspend fun setDefaultShoe(shoeId: Long)

    @Query(
        """
        SELECT shoes.*,
               (shoes.initialDistanceMeters + COALESCE(SUM(CASE WHEN runs.status = 'COMPLETED' THEN runs.distanceMeters ELSE 0.0 END), 0.0)) AS totalDistanceMeters
        FROM shoes
        LEFT JOIN runs ON runs.shoeId = shoes.id
        GROUP BY shoes.id
        ORDER BY shoes.isRetired ASC, shoes.isDefault DESC, shoes.createdAtMs DESC, shoes.id DESC
        """,
    )
    fun observeAllWithDistance(): Flow<List<ShoeWithDistance>>

    @Query("SELECT * FROM shoes ORDER BY id ASC")
    suspend fun getAll(): List<ShoeEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(shoes: List<ShoeEntity>): List<Long>

    @Query("DELETE FROM shoes")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM shoes")
    fun observeCount(): Flow<Int>
}
