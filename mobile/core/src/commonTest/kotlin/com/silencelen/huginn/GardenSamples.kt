package com.silencelen.huginn

import com.silencelen.huginn.data.GardenBehind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What is behind a garden that is so [wide], and has the row [line] where the ground begins; without the pixels of what is far off. */
@Serializable
internal data class GardenSampled(val wide: Int, val line: Int, val behind: GardenBehind)

/** Those that the server has written: with none, one and two trees more for the old ones. */
internal object GardenSamples { val all: List<GardenSampled> = Json { ignoreUnknownKeys = true }.decodeFromString(GARDEN_SAMPLE) }
