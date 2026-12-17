package com.robinworld.runtracker.data.repository

import androidx.room.withTransaction
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.ShoeDao
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.db.ShoeWithDistance
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class ShoeRepository @Inject constructor(
    private val database: RunTrackerDatabase,
    private val shoeDao: ShoeDao,
) {
    suspend fun insertShoe(shoe: ShoeEntity): Long {
        val normalized = if (shoe.isRetired && shoe.isDefault) {
            shoe.copy(isDefault = false)
        } else {
            shoe
        }
        return database.withTransaction {
            val insertedId = shoeDao.insert(normalized)
            if (normalized.isDefault) {
                shoeDao.setDefaultShoe(insertedId)
            }
            insertedId
        }
    }

    suspend fun updateShoe(shoe: ShoeEntity) {
        val normalized = if (shoe.isRetired && shoe.isDefault) {
            shoe.copy(isDefault = false)
        } else {
            shoe
        }
        database.withTransaction {
            if (normalized.id <= 0L) return@withTransaction
            val updatedRows = shoeDao.update(normalized)
            if (updatedRows > 0 && normalized.isDefault) {
                shoeDao.setDefaultShoe(normalized.id)
            }
        }
    }

    suspend fun deleteShoeById(shoeId: Long) = shoeDao.deleteById(shoeId)

    suspend fun getShoeById(shoeId: Long): ShoeEntity? = shoeDao.getById(shoeId)

    fun observeAllShoes(): Flow<List<ShoeEntity>> = shoeDao.observeAll()

    fun observeActiveShoes(): Flow<List<ShoeEntity>> = shoeDao.observeActive()

    fun observeAllShoesWithDistance(): Flow<List<ShoeWithDistance>> =
        shoeDao.observeAllWithDistance()

    suspend fun getDefaultShoe(): ShoeEntity? = shoeDao.getDefaultShoe()

    suspend fun setDefaultShoe(shoeId: Long) {
        database.withTransaction {
            val target = shoeDao.getById(shoeId) ?: return@withTransaction
            if (!target.isRetired) {
                shoeDao.setDefaultShoe(shoeId)
            }
        }
    }
}
