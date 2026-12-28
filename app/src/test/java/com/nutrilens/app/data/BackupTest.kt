package com.nutrilens.app.data

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupTest {
    private val data = BackupData(
        settings = SettingsEntity(apiKey = "test-gemini", nanoApiKey = "test-nano", nanoApiEndpoint = "private-endpoint"),
        meals = listOf(MealEntity("m", "2026-01-02", "13:45", "Суп", 150.0, 3.0, 3.0, 25.0)),
        items = listOf(MealItemEntity("i", "m", "Суп", 300.0, calories = 150.0, protein = 3.0, fat = 3.0, carbs = 25.0)),
        favorites = emptyList(), weights = listOf(WeightEntity("2026-01-02", 75.0)),
        water = emptyList(), workouts = emptyList(), habits = emptyList(),
        measurements = emptyList(), activity = emptyList(), checkIns = emptyList(), chat = emptyList()
    )

    @Test
    fun rejectsInvalidBackupsBeforeRestore() {
        val root = Json.parseToJsonElement(BackupCodec.encode(data)).jsonObject
        for (invalid in listOf(
            "{}", """{"meals":[]}""", JsonObject(root - "weights").toString(),
            JsonObject(root + ("chat_history" to JsonObject(emptyMap()))).toString(),
            JsonObject(root + ("version" to JsonPrimitive(99))).toString(),
            BackupCodec.encode(data.copy(items = listOf(data.items!!.single().copy(mealId = "missing"))))
        )) {
            assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(invalid) }
        }
    }

    @Test
    fun secretsAreExcludedInBothDirections() {
        val text = BackupCodec.encode(data)
        for (value in listOf("test-nano", "test-gemini", "private-endpoint", "leaderboard_player_secret")) {
            assertFalse(text.contains(value))
        }
        val unsecured = BackupCodec.json.encodeToJsonElement(data.copy(images = emptyList())).toString()
        assertTrue(BackupCodec.decode(unsecured).settings!!.apiKey.isEmpty())
        assertTrue(BackupCodec.decode(unsecured).settings!!.nanoApiKey.isEmpty())
    }

    @Test
    fun zipRestoresMealItemsAndFileContentsOnAnotherDevice() {
        val dir = Files.createTempDirectory("nutri-backup").toFile()
        try {
            val photos = File(dir, "photos").apply { mkdir() }
            val images = listOf("FULL", "THUMB").map { kind ->
                val path = File(photos, "$kind.jpg").apply { writeText(kind) }
                MealImageEntity(kind, "m", path.absolutePath, kind)
            }
            val file = File(dir, "snapshot.zip")
            BackupArchive.write(data.copy(images = images), dir, file.outputStream())
            photos.deleteRecursively()
            val dest = File(dir, "import").apply { mkdir() }
            val result = BackupArchive.read(file, dest)
            assertEquals(data.items, result.items)
            assertEquals(data.meals, result.meals)
            assertEquals(listOf("FULL", "THUMB"), result.images!!.map { File(it.path).readText() })
            assertTrue(result.images.all { File(it.path).parentFile == dest })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun webCheckInsActivityAndProviderAreConverted() {
        val web = """{
            "source":"nutrilens-web","version":1,"settings":{"apiMode":"free","sex":null,"fatBurnPace":null,
            "program":{"currentPhase":1,"phases":[{"pausedDays":1},{"pausedDays":4}]}},
            "meals":[],"weights":[],"favorites":[],"workouts":[],"water":[],"habits":[],
            "daily_activity":[{"date":"2026-01-02","steps":4500}],
            "checkins":[{"date":"2026-01-02","weight":75,"planAfter":{"calories":2100},"signal":"yellow"}]
        }"""
        val result = BackupCodec.decode(web)
        assertEquals("free", result.settings!!.analysisMode)
        assertEquals(4, Json.parseToJsonElement(result.settings.fatBurnProgram!!).jsonObject["pausedDays"]!!.jsonPrimitive.int)
        assertEquals(4500, result.activity!!.single().steps)
        assertEquals(2100.0, result.checkIns!!.single().caloriesAfter)
        assertEquals("yellow", result.checkIns.single().muscleSignal)
    }
}
