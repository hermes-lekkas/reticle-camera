package com.nokt.camera.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.recipeDataStore: DataStore<Preferences> by preferencesDataStore(name = "reticle_recipes")

@Serializable
data class FilmRecipe(
    val id: String,
    val name: String,
    val lutId: String,
    val lutIntensity: Float = 0.85f,
    val exposureEv: Float = 0f,
    val contrast: Float = 1f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val temperature: Float = 0f,
    val saturation: Float = 1f,
    val halationAmount: Float = 0f,
    val grainAmount: Float = 0f,
    val vignetteAmount: Float = 0.15f,
    val isBuiltIn: Boolean = false
)

class FilmRecipeStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val keyCustomRecipes = stringPreferencesKey("custom_film_recipes_json")

    val recipesFlow: Flow<List<FilmRecipe>> = context.recipeDataStore.data.map { prefs ->
        val raw = prefs[keyCustomRecipes]
        val custom = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<FilmRecipe>>(raw) }.getOrDefault(emptyList())
        }
        BUILT_IN_RECIPES + custom
    }

    suspend fun saveCustomRecipe(recipe: FilmRecipe) {
        val withId = recipe.copy(
            id = if (recipe.id.isBlank()) "recipe_${UUID.randomUUID().toString().take(8)}" else recipe.id,
            isBuiltIn = false
        )
        context.recipeDataStore.edit { prefs ->
            val current = prefs[keyCustomRecipes]?.let {
                runCatching { json.decodeFromString<List<FilmRecipe>>(it) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = current.filterNot { it.id == withId.id } + withId
            prefs[keyCustomRecipes] = json.encodeToString(updated)
        }
    }

    suspend fun deleteCustomRecipe(recipeId: String) {
        context.recipeDataStore.edit { prefs ->
            val current = prefs[keyCustomRecipes]?.let {
                runCatching { json.decodeFromString<List<FilmRecipe>>(it) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = current.filterNot { it.id == recipeId }
            prefs[keyCustomRecipes] = json.encodeToString(updated)
        }
    }

    companion object {
        val BUILT_IN_RECIPES = listOf(
            FilmRecipe(
                id = "builtin_street_noir",
                name = "Street Noir",
                lutId = "nokt_mono_hc",
                lutIntensity = 1.0f,
                contrast = 1.12f,
                shadows = -0.15f,
                grainAmount = 0.34f,
                vignetteAmount = 0.28f,
                isBuiltIn = true
            ),
            FilmRecipe(
                id = "builtin_cinema_halide",
                name = "Cinema Halation",
                lutId = "nokt_authentic",
                lutIntensity = 0.90f,
                contrast = 1.06f,
                highlights = -0.10f,
                temperature = 0.12f,
                halationAmount = 0.45f,
                grainAmount = 0.22f,
                vignetteAmount = 0.22f,
                isBuiltIn = true
            ),
            FilmRecipe(
                id = "builtin_clean_editorial",
                name = "Clean Editorial",
                lutId = "nokt_authentic",
                lutIntensity = 0.72f,
                contrast = 1.02f,
                shadows = 0.10f,
                saturation = 0.94f,
                grainAmount = 0.08f,
                vignetteAmount = 0.10f,
                isBuiltIn = true
            )
        )
    }
}
