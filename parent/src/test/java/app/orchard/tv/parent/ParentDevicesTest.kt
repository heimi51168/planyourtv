package app.orchard.tv.parent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentDevicesTest {
    private val livingRoom = "http://192.0.2.10:8790/abcd2345/quiz"
    private val livingRoomAerial = "http://192.0.2.10:8790/abcd2345/"
    private val livingRoomPersonalize =
        "http://192.0.2.10:8790/abcd2345/kidswall/2345abcd6789efgh/"
    private val study = "http://192.0.2.11:8790/efgh6789/quiz"

    private fun device(
        token: String = "abcd2345",
        type: PageType = PageType.PARENT,
        name: String = "Living room",
        url: String = livingRoom,
        autoName: Boolean = true,
        lastUsedAt: Long = 1_000L,
    ) = PairedDevice(token, type, name, url, autoName, lastUsedAt)

    @Test
    fun keysAnEntryByTokenAndPageType() {
        assertEquals("abcd2345:parent", ParentDevices.entryKey("abcd2345", PageType.PARENT))
        assertEquals(
            "abcd2345:personalize",
            ParentDevices.entryKey("abcd2345", PageType.PERSONALIZE),
        )
        assertEquals("abcd2345:aerial", ParentDevices.entryKey("abcd2345", PageType.AERIAL))
    }

    @Test
    fun migratesTheLegacySingleAddress() {
        val snapshot = ParentDevices.load(null, livingRoom, "TV 1")

        assertEquals(1, snapshot.devices.size)
        assertEquals("abcd2345:parent", snapshot.devices.single().key)
        assertEquals(PageType.PARENT, snapshot.devices.single().type)
        assertEquals("TV 1", snapshot.devices.single().name)
        assertEquals(livingRoom, snapshot.devices.single().url)
        assertTrue(snapshot.devices.single().autoName)
        assertEquals("abcd2345:parent", snapshot.currentKey)
        assertTrue(snapshot.devices.single().lastUsedAt > 0L)
    }

    @Test
    fun keepsTheLegacyParentFragment() {
        val snapshot = ParentDevices.load(
            stored = null,
            legacyUrl = "http://192.0.2.10:8790/abcd2345/quiz#parent",
            defaultName = "TV 1",
        )

        assertEquals("http://192.0.2.10:8790/abcd2345/quiz#parent", snapshot.devices.single().url)
    }

    @Test
    fun ignoresABrokenStoredListAndFallsBackToLegacy() {
        val snapshot = ParentDevices.load("{not json", livingRoom, "TV 1")

        assertEquals(livingRoom, snapshot.devices.single().url)
    }

    @Test
    fun roundTripsEveryPageType() {
        val original = DeviceSnapshot(
            devices = listOf(
                device(name = "Living room", autoName = false, lastUsedAt = 2_000L),
                device(
                    type = PageType.AERIAL,
                    url = livingRoomAerial,
                    name = "Living room",
                    autoName = false,
                    lastUsedAt = 1_800L,
                ),
                device(
                    type = PageType.PERSONALIZE,
                    url = livingRoomPersonalize,
                    name = "Living room",
                    autoName = false,
                    lastUsedAt = 1_500L,
                ),
                device(
                    token = "efgh6789",
                    name = "Study",
                    url = study,
                    lastUsedAt = 1_000L,
                ),
            ),
            currentKey = "abcd2345:personalize",
        )

        val decoded = ParentDevices.decode(ParentDevices.encode(original))

        assertEquals(original.devices, decoded.devices)
        assertEquals("abcd2345:personalize", decoded.currentKey)
    }

    @Test
    fun repairsAMissingCurrentEntry() {
        val stored = ParentDevices.encode(
            DeviceSnapshot(
                devices = listOf(
                    device(lastUsedAt = 1_000L),
                    device(
                        token = "efgh6789",
                        name = "Study",
                        url = study,
                        lastUsedAt = 5_000L,
                    ),
                ),
                currentKey = "gone0000",
            ),
        )

        val decoded = ParentDevices.decode(stored)

        assertEquals("efgh6789:parent", decoded.currentKey)
    }

    @Test
    fun resolvesALegacyTokenCurrentKeyToTheParentEntry() {
        val stored = """
            {"version":1,"current":"abcd2345","devices":[
              {"key":"abcd2345","name":"Living room","url":"$livingRoom","lastUsed":10},
              {"key":"abcd2345","name":"Living room","url":"$livingRoomPersonalize","lastUsed":20}
            ]}
        """.trimIndent()

        val decoded = ParentDevices.decode(stored)

        assertEquals(2, decoded.devices.size)
        assertEquals("abcd2345:parent", decoded.currentKey)
        assertFalse(decoded.devices.first { it.type == PageType.PARENT }.autoName)
    }

    @Test
    fun dropsRowsThatAreNotTvPages() {
        val stored = """
            {"version":1,"current":"abcd2345","devices":[
              {"key":"abcd2345","name":"Living room","url":"$livingRoom","lastUsed":10},
              {"key":"bad","name":"Broken","url":"http://192.0.2.10:8790/","lastUsed":20}
            ]}
        """.trimIndent()

        val decoded = ParentDevices.decode(stored)

        assertEquals(1, decoded.devices.size)
        assertEquals("abcd2345:parent", decoded.devices.single().key)
    }

    @Test
    fun treatsTheUrlAsTheSourceOfTypeAndKey() {
        val stored = """
            {"version":2,"current":"abcd2345:parent","devices":[
              {"token":"abcd2345","type":"parent","name":"Kids","url":"$livingRoomPersonalize",
               "autoName":true,"lastUsed":10}
            ]}
        """.trimIndent()

        val decoded = ParentDevices.decode(stored)

        assertEquals(PageType.PERSONALIZE, decoded.devices.single().type)
        assertEquals("abcd2345:personalize", decoded.devices.single().key)
        assertEquals(livingRoomPersonalize, decoded.devices.single().url)
    }

    @Test
    fun keepsOnlyTheNewestCopyOfAnEntry() {
        val stored = """
            {"version":1,"current":"abcd2345","devices":[
              {"key":"abcd2345","name":"Old","url":"http://192.0.2.10:8790/abcd2345/quiz","lastUsed":10},
              {"key":"abcd2345","name":"New","url":"http://192.0.2.20:8790/abcd2345/quiz","lastUsed":20}
            ]}
        """.trimIndent()

        val decoded = ParentDevices.decode(stored)

        assertEquals(1, decoded.devices.size)
        assertEquals("New", decoded.devices.single().name)
        assertEquals("http://192.0.2.20:8790/abcd2345/quiz", decoded.devices.single().url)
    }

    @Test
    fun upsertUpdatesTheSameEntryAfterAnIpChange() {
        val existing = listOf(device(lastUsedAt = 1_000L))
        val moved = device(url = "http://192.0.2.20:8790/abcd2345/quiz", lastUsedAt = 2_000L)

        val result = ParentDevices.upsert(existing, moved)

        assertEquals(1, result.size)
        assertEquals(moved.url, result.single().url)
        assertEquals(moved.lastUsedAt, result.single().lastUsedAt)
    }

    @Test
    fun upsertKeepsTheSiblingEntryAndMovesItsOrigin() {
        val existing = listOf(
            device(lastUsedAt = 1_000L),
            device(
                type = PageType.PERSONALIZE,
                url = livingRoomPersonalize,
                autoName = false,
                lastUsedAt = 2_000L,
            ),
        )
        val moved = device(
            url = "http://192.0.2.20:8790/abcd2345/quiz",
            lastUsedAt = 3_000L,
            autoName = false,
        )

        val result = ParentDevices.upsert(existing, moved)

        assertEquals(2, result.size)
        assertEquals(
            "http://192.0.2.20:8790/abcd2345/kidswall/2345abcd6789efgh/",
            result.first { it.type == PageType.PERSONALIZE }.url,
        )
        assertEquals(moved.url, result.first { it.type == PageType.PARENT }.url)
        assertFalse(result.first { it.type == PageType.PERSONALIZE }.autoName)
    }

    @Test
    fun upsertReplacesAStaleTokenOnTheSameOrigin() {
        val existing = listOf(
            device(lastUsedAt = 1_000L),
            device(type = PageType.PERSONALIZE, url = livingRoomPersonalize, lastUsedAt = 1_500L),
        )
        val sameOriginReset = device(
            token = "wxyz9876",
            name = "Study",
            url = "http://192.0.2.10:8790/wxyz9876/quiz",
            lastUsedAt = 2_000L,
        )

        val result = ParentDevices.upsert(existing, sameOriginReset)

        assertEquals(1, result.size)
        assertEquals("wxyz9876:parent", result.single().key)
    }

    @Test
    fun upsertAddsADifferentTvAlongsideTheSiblings() {
        val result = ParentDevices.upsert(
            listOf(
                device(),
                device(type = PageType.PERSONALIZE, url = livingRoomPersonalize),
            ),
            device(token = "efgh6789", name = "Study", url = study, lastUsedAt = 2_000L),
        )

        assertEquals(
            setOf("abcd2345:parent", "abcd2345:personalize", "efgh6789:parent"),
            result.map { it.key }.toSet(),
        )
    }

    @Test
    fun renamingOneEntryRenamesBothPages() {
        val devices = listOf(
            device(autoName = true),
            device(type = PageType.PERSONALIZE, url = livingRoomPersonalize, autoName = true),
            device(token = "efgh6789", name = "Study", url = study),
        )

        val result = ParentDevices.rename(devices, "abcd2345", "  Kids \n TV  ")

        assertEquals(2, result.count { it.name == "Kids TV" })
        assertEquals(2, result.count { it.token == "abcd2345" && !it.autoName })
        assertEquals("Study", result.first { it.token == "efgh6789" }.name)
        assertTrue(result.first { it.token == "efgh6789" }.autoName)
    }

    @Test
    fun renamingIgnoresABlankName() {
        val devices = listOf(device(name = "Living room"))

        assertEquals(devices, ParentDevices.rename(devices, "abcd2345", "   "))
    }

    @Test
    fun autoNameOnlyReplacesTheEntriesTheCallerAllows() {
        val devices = listOf(
            device(name = "TV 1", autoName = true),
            device(type = PageType.PERSONALIZE, url = livingRoomPersonalize, autoName = false),
        )

        val result = ParentDevices.applyAutoName(devices, "abcd2345", "Xiaomi TV") {
            it.autoName
        }

        assertEquals("Xiaomi TV", result.first { it.type == PageType.PARENT }.name)
        assertEquals("Living room", result.first { it.type == PageType.PERSONALIZE }.name)
        assertTrue(result.first { it.type == PageType.PARENT }.autoName)
    }

    @Test
    fun normalizesNames() {
        assertEquals("Kids TV", ParentDevices.normalizeName("  Kids \n TV  "))
        assertEquals("Привет", ParentDevices.normalizeName("Привет"))
        assertNull(ParentDevices.normalizeName(null))
        assertNull(ParentDevices.normalizeName("   "))
        assertEquals(
            ParentDevices.MAX_NAME_LENGTH,
            ParentDevices.normalizeName("x".repeat(80))!!.length,
        )
    }

    @Test
    fun sortsTheCurrentEntryFirst() {
        val older = device(lastUsedAt = 1_000L)
        val newer = device(token = "efgh6789", name = "Study", url = study, lastUsedAt = 9_000L)

        val result = ParentDevices.sorted(listOf(newer, older), currentKey = "abcd2345:parent")

        assertEquals(listOf("abcd2345:parent", "efgh6789:parent"), result.map { it.key })
    }

    @Test
    fun newSnapshotFallsBackToTheNewestEntry() {
        val snapshot = DeviceSnapshot(
            devices = listOf(
                device(lastUsedAt = 1_000L),
                device(
                    type = PageType.PERSONALIZE,
                    url = livingRoomPersonalize,
                    lastUsedAt = 5_000L,
                ),
            ),
            currentKey = null,
        )

        assertEquals("abcd2345:personalize", snapshot.current()?.key)
        assertEquals("abcd2345:personalize", snapshot.normalized().currentKey)
    }
}