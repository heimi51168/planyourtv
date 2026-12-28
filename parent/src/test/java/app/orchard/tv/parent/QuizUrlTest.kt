package app.orchard.tv.parent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizUrlTest {
    private val parent = "http://192.0.2.10:8790/abcd2345/quiz"
    private val aerial = "http://192.0.2.10:8790/abcd2345/"
    private val personalize =
        "http://192.0.2.10:8790/abcd2345/kidswall/2345abcd6789efgh/"

    @Test
    fun keepsTheExactQrAddress() {
        assertEquals(parent, QuizUrl.normalize(parent))
    }

    @Test
    fun addsTheDefaultScheme() {
        assertEquals(parent, QuizUrl.normalize("192.0.2.10:8790/abcd2345/quiz"))
    }

    @Test
    fun normalizesATrailingSlash() {
        assertEquals(parent, QuizUrl.normalize("$parent/"))
    }

    @Test
    fun keepsTheAerialPersonalizePageAddress() {
        // The TV's Personalize sheet prints the token root; its assets and API are relative to
        // that directory, so the trailing slash is mandatory and the path must not become /quiz.
        assertEquals(aerial, QuizUrl.normalize(aerial))
        assertEquals(aerial, QuizUrl.normalize("http://192.0.2.10:8790/abcd2345"))
    }

    @Test
    fun classifiesTheAerialPersonalizePage() {
        val target = QuizUrl.classify(aerial)

        assertEquals(PageType.AERIAL, target?.type)
        assertEquals("abcd2345", target?.token)
        assertEquals(aerial, target?.url)
        assertNull(target?.sessionId)
    }

    @Test
    fun extractsAnAddressFromScannedText() {
        assertEquals(
            parent,
            QuizUrl.normalize("Parent Center\nhttp://192.0.2.10:8790/abcd2345/quiz\n"),
        )
    }

    @Test
    fun keepsTheParentCenterFragment() {
        assertEquals("$parent#parent", QuizUrl.normalize("$parent#parent"))
        assertEquals("$parent#parent", QuizUrl.normalize("http://192.0.2.10:8790/abcd2345/#parent"))
    }

    @Test
    fun dropsUnknownParentFragments() {
        assertEquals(parent, QuizUrl.normalize("$parent#something"))
    }

    @Test
    fun classifiesTheParentCenterPage() {
        val target = QuizUrl.classify("$parent#parent")

        assertEquals(PageType.PARENT, target?.type)
        assertEquals("abcd2345", target?.token)
        assertEquals("$parent#parent", target?.url)
        assertNull(target?.sessionId)
    }

    @Test
    fun classifiesThePersonalizePage() {
        val target = QuizUrl.classify(personalize)

        assertEquals(PageType.PERSONALIZE, target?.type)
        assertEquals("abcd2345", target?.token)
        assertEquals("2345abcd6789efgh", target?.sessionId)
        assertEquals(personalize, target?.url)
    }

    @Test
    fun restoresTheMandatoryTrailingSlash() {
        assertEquals(
            personalize,
            QuizUrl.normalize("http://192.0.2.10:8790/abcd2345/kidswall/2345abcd6789efgh"),
        )
        assertEquals(
            personalize,
            QuizUrl.normalize("http://192.0.2.10:8790/abcd2345/kidswall/2345abcd6789efgh/"),
        )
    }

    @Test
    fun keepsTheAerialFragmentAndQuery() {
        assertEquals("$aerial#embed=phone", QuizUrl.normalize("$aerial#embed=phone"))
        assertEquals("${aerial}?from=tv", QuizUrl.normalize("${aerial}?from=tv"))
    }

    @Test
    fun keepsThePersonalizeFragmentAndQuery() {
        assertEquals(
            "$personalize#embed=phone",
            QuizUrl.normalize("$personalize#embed=phone"),
        )
        assertEquals(
            "${personalize}?from=tv",
            QuizUrl.normalize("${personalize}?from=tv"),
        )
    }

    @Test
    fun keepsAParentQuery() {
        assertEquals(
            "$parent?from=tv#parent",
            QuizUrl.normalize("$parent?from=tv#parent"),
        )
    }

    @Test
    fun rejectsMalformedSessions() {
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/abcd2345/kidswall/"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/abcd2345/kidswall/2345abcd6789efg/"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/abcd2345/kidswall/2345abcd6789efgi/"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/abcd2345/kidswall/2345abcd6789efgh/x"))
    }

    @Test
    fun deviceKeyIsTheStableToken() {
        assertEquals("abcd2345", QuizUrl.deviceKey(parent))
        assertEquals("abcd2345", QuizUrl.deviceKey(aerial))
        assertEquals("abcd2345", QuizUrl.deviceKey("http://192.0.2.10:8790/abcd2345/#parent"))
        assertEquals("abcd2345", QuizUrl.deviceKey("http://192.0.2.20:8790/abcd2345/quiz"))
        assertEquals("abcd2345", QuizUrl.deviceKey(personalize))
        assertNull(QuizUrl.deviceKey("http://192.0.2.10:8790/"))
    }

    @Test
    fun keepsHttps() {
        assertEquals(
            "https://tv.example:9443/abcd2345/quiz",
            QuizUrl.normalize("https://tv.example:9443/abcd2345/quiz"),
        )
    }

    @Test
    fun rejectsOtherSchemes() {
        assertNull(QuizUrl.normalize("ftp://192.0.2.10/abcd2345/quiz"))
        assertNull(QuizUrl.normalize("file:///sdcard/abcd2345/quiz"))
    }

    @Test
    fun rejectsWrongPages() {
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/quiz"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/kidswall"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/abcd2345/other"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/"))
    }

    @Test
    fun rejectsAddressesWithCredentials() {
        assertNull(QuizUrl.normalize("http://parent:secret@192.0.2.10:8790/abcd2345/quiz"))
    }

    @Test
    fun rejectsTokensOutsideTheTvAlphabet() {
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/abc/quiz"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/abcd234i/quiz"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/ABCD2345/quiz"))
        assertNull(QuizUrl.normalize("http://192.0.2.10:8790/abcd23456/quiz"))
    }

    @Test
    fun buildsTokenGuardedApiAddresses() {
        assertEquals(
            "http://192.0.2.10:8790/abcd2345/api/tv-info",
            QuizUrl.apiUrl(parent, "api/tv-info"),
        )
        assertEquals(
            "http://192.0.2.10:8790/abcd2345/kidswall/new",
            QuizUrl.apiUrl(personalize, "/kidswall/new"),
        )
        assertNull(QuizUrl.apiUrl(parent, " "))
    }

    @Test
    fun buildsPersonalizeSessionAddresses() {
        assertEquals(
            "http://192.0.2.10:8790/abcd2345/kidswall/2345abcd6789efgh/",
            QuizUrl.sessionUrl(parent, "2345abcd6789efgh"),
        )
        assertNull(QuizUrl.sessionUrl(parent, "short"))
        assertNull(QuizUrl.sessionUrl(parent, "2345abcd6789efgi"))
    }

    @Test
    fun recognisesSessionIds() {
        assertTrue(QuizUrl.isSessionId("2345abcd6789efgh"))
        assertFalse(QuizUrl.isSessionId("2345abcd6789efg"))
        assertFalse(QuizUrl.isSessionId("2345abcd6789efgi"))
    }

    @Test
    fun movesAPageToAnotherOriginWithoutChangingItsPath() {
        assertEquals(
            "http://192.0.2.20:8791/abcd2345/kidswall/2345abcd6789efgh/#embed=phone",
            QuizUrl.withOrigin(
                "$personalize#embed=phone",
                "http://192.0.2.20:8791/efgh6789/quiz",
            ),
        )
        assertNull(QuizUrl.withOrigin(parent, "ftp://192.0.2.20/efgh6789/quiz"))
    }

    @Test
    fun comparesOriginsIgnoringThePath() {
        assertTrue(
            QuizUrl.sameOrigin(
                parent,
                "http://192.0.2.10:8790/api/quiz/start",
            ),
        )
        assertTrue(QuizUrl.sameOrigin(parent, personalize))
        assertFalse(
            QuizUrl.sameOrigin(
                parent,
                "http://192.0.2.10:8791/abcd2345/quiz",
            ),
        )
        assertFalse(
            QuizUrl.sameOrigin(
                parent,
                "https://192.0.2.10:8790/abcd2345/quiz",
            ),
        )
    }

    @Test
    fun treatsDefaultPortsAsEqual() {
        assertTrue(QuizUrl.sameOrigin("http://tv.example/a/quiz", "http://tv.example:80/a/quiz"))
    }

    @Test
    fun recognisesTheSameDocumentIgnoringOnlyTheFragment() {
        // Re-scanning the page already shown must be detected: loadUrl would be a
        // same-document fragment navigation and keep the stale page.
        assertTrue(QuizUrl.sameDocument(parent, "$parent#parent"))
        assertTrue(QuizUrl.sameDocument("$parent#parent", parent))
        assertTrue(QuizUrl.sameDocument(parent, parent))
        assertTrue(QuizUrl.sameDocument("$aerial#looks", "$aerial#embed=phone"))
        assertFalse(QuizUrl.sameDocument(parent, aerial))
        assertFalse(QuizUrl.sameDocument(parent, "http://192.0.2.10:8790/efgh6789/quiz#parent"))
        assertFalse(QuizUrl.sameDocument(parent, "http://192.0.2.10:8791/abcd2345/quiz#parent"))
        assertFalse(QuizUrl.sameDocument("$parent?a=1", "$parent?a=2#parent"))
        assertFalse(QuizUrl.sameDocument("about:blank", parent))
    }
}
