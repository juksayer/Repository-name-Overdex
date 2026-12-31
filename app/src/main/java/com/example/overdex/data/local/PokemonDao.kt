package com.example.overdex.data.local

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface PokemonDao {

    @Query("""
        SELECT * FROM pokemon
        WHERE
            name LIKE :query
            OR id LIKE :query
            OR region LIKE :query
            OR typesJson LIKE :query
            OR fastMovesJson LIKE :query
            OR chargedMovesJson LIKE :query
        ORDER BY id ASC
    """)
    fun searchPokemon(query: String): PagingSource<Int, PokemonEntity>

    @Query("""
        SELECT * FROM pokemon
        WHERE id BETWEEN :firstDex AND :lastDex
          AND (name LIKE :query OR CAST(id AS TEXT) LIKE :query OR region LIKE :query)
          AND (:type IS NULL OR typesJson LIKE :type)
        ORDER BY id ASC
    """)
    fun searchPokemonInDexRange(query: String, firstDex: Int, lastDex: Int, type: String?): PagingSource<Int, PokemonEntity>

    @Query("""
    SELECT * FROM pokemon
    WHERE typesJson LIKE :type
    ORDER BY id ASC
""")
    fun getPokemonByType(type: String): PagingSource<Int, PokemonEntity>

    @Query("SELECT * FROM pokemon ORDER BY id ASC")
    fun getAllPokemon(): PagingSource<Int, PokemonEntity>

    @Query("SELECT * FROM pokemon WHERE id = :id LIMIT 1")
    suspend fun getPokemonById(id: Int): PokemonEntity?

    @Query("SELECT * FROM pokemon WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun getPokemonByName(name: String): PokemonEntity?

    @Query("SELECT name FROM pokemon")
    suspend fun getAllPokemonNames(): List<String>

    @Query("SELECT * FROM pokemon ORDER BY id ASC")
    suspend fun getRegistrationCatalogue(): List<PokemonEntity>

    @Query("SELECT id, fastMovesJson, chargedMovesJson FROM pokemon WHERE id BETWEEN 1 AND 1025")
    suspend fun readMoveIndex(): List<PokemonMoveIndex>

    @Update(entity = PokemonEntity::class)
    suspend fun updateMoveIndex(rows: List<PokemonMoveIndex>): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun seedMissing(rows: List<PokemonEntity>)

    @Query("SELECT COUNT(*) FROM pokemon")
    suspend fun getCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(pokemon: List<PokemonEntity>)

    @Query("DELETE FROM pokemon")
    suspend fun clearAll()
}
