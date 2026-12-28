package com.planyourtv.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRulesAllowedPackagesTest {
    @Test
    fun defaultRulesAllowAllApps() {
        val rules = LocalRules.DEFAULTS
        assertEquals(setOf(ALL_VALID_APP), rules.effectiveAllowedPackages)
        assertFalse(rules.usesAppSelection)
        assertEquals(LocalRulesError.NONE, rules.validationError())
    }

    @Test
    fun anEmptyListMeansNoEntertainmentAppsForEverySchema() {
        // V42 has no legacy migration: an empty entertainment list is explicit and is preserved
        // as "no entertainment apps", regardless of the schemaVersion on the document.
        val rules = LocalRules(schemaVersion = 1, allowedPackages = emptySet())
        assertTrue(rules.effectiveAllowedPackages.isEmpty())
        assertTrue(rules.usesAppSelection)
        assertTrue(rules.normalized().allowedPackages.isEmpty())
        assertEquals(LocalRules.CURRENT_SCHEMA_VERSION, rules.normalized().schemaVersion)
    }

    @Test
    fun schema2EmptyListMeansNoEntertainmentApps() {
        val rules = LocalRules(schemaVersion = 2, allowedPackages = emptySet())
        assertTrue(rules.effectiveAllowedPackages.isEmpty())
        assertTrue(rules.usesAppSelection)
        assertTrue(rules.normalized().allowedPackages.isEmpty())
        assertEquals(LocalRulesError.NONE, rules.validationError())
    }

    @Test
    fun explicitListIsPreservedAndNormalized() {
        val rules = LocalRules(allowedPackages = setOf("com.example.kids"))
        assertTrue(rules.usesAppSelection)
        assertEquals(setOf("com.example.kids"), rules.effectiveAllowedPackages)
        assertEquals(setOf("com.example.kids"), rules.normalized().allowedPackages)
    }

    @Test
    fun studyPackagesAreSeparateFromEntertainment() {
        val rules = LocalRules(
            allowedPackages = setOf("com.example.tv", "com.example.study"),
            studyPackages = setOf("com.example.study"),
        )
        assertEquals(setOf("com.example.study"), rules.effectiveStudyPackages)
        // Study has higher precedence than entertainment, so the overlapping package is removed
        // from the effective entertainment scope even if a stale caller left it in both lists.
        assertEquals(setOf("com.example.tv"), rules.effectiveAllowedPackages)
        assertEquals(setOf("com.example.tv"), rules.normalized().allowedPackages)
        assertEquals(LocalRulesError.NONE, rules.validationError())
        assertTrue(rules.hasStudyMode)
    }

    @Test
    fun studyModeIsUnavailableWithoutStudyPackages() {
        assertFalse(LocalRules.DEFAULTS.hasStudyMode)
        assertFalse(LocalRules(allowedPackages = emptySet()).hasStudyMode)
    }

    @Test
    fun timedPackagesExcludeStudyAppsEvenWhenStaleDataOverlaps() {
        val rules = LocalRules(
            allowedPackages = setOf("com.example.tv", "com.example.study"),
            studyPackages = setOf("com.example.study"),
        )
        assertEquals(
            setOf("com.example.tv"),
            rules.effectiveTimedPackages(setOf("com.example.tv", "com.example.study")),
        )
    }

    @Test
    fun sentinelCollapsesEverythingElse() {
        val rules = LocalRules(
            allowedPackages = setOf("com.example.kids", ALL_VALID_APP),
        )
        assertEquals(setOf(ALL_VALID_APP), rules.normalized().allowedPackages)
        assertFalse(rules.normalized().usesAppSelection)
    }

    @Test
    fun studySentinelAndMalformedNamesAreInvalid() {
        assertEquals(
            LocalRulesError.INVALID_STUDY_PACKAGES,
            LocalRules(studyPackages = setOf(ALL_VALID_APP)).validationError(),
        )
        assertEquals(
            LocalRulesError.INVALID_STUDY_PACKAGES,
            LocalRules(studyPackages = setOf("com.example kids")).validationError(),
        )
    }

    @Test
    fun makerChildEnvironmentsAreNeverACategory() {
        val rules = LocalRules(
            allowedPackages = setOf("com.example.tv", "com.oplus.studycenter"),
            studyPackages = setOf("com.example.study", "com.hihonor.edulauncher"),
            unlimitedPackages = setOf("com.example.always", "com.vivo.childrenmode"),
        )
        assertEquals(setOf("com.example.study"), rules.effectiveStudyPackages)
        assertEquals(setOf("com.example.always"), rules.effectiveUnlimitedPackages)
        assertEquals(setOf("com.example.tv"), rules.effectiveAllowedPackages)
        assertFalse("com.oplus.studycenter" in rules.sessionVisiblePackages(emptySet()))
        assertFalse("com.vivo.childrenmode" in rules.sessionVisiblePackages(emptySet()))
        // Every stored category is stripped by normalization, so a later web/cloud save cannot
        // carry a child environment back into any list.
        val normalized = rules.normalized()
        assertEquals(setOf("com.example.study"), normalized.studyPackages)
        assertEquals(setOf("com.example.always"), normalized.unlimitedPackages)
        assertEquals(setOf("com.example.tv"), normalized.allowedPackages)
    }

    @Test
    fun allAppsExpansionStillDropsMakerChildEnvironments() {
        val rules = LocalRules(allowedPackages = setOf(ALL_VALID_APP))
        val installed = setOf("com.example.tv", "com.xiaomi.kidspace")
        assertEquals(setOf("com.example.tv"), rules.effectiveTimedPackages(installed))
        assertEquals(setOf("com.example.tv"), rules.sessionVisiblePackages(installed))
    }

    @Test
    fun blankOrUnsafePackageNamesAreInvalid() {
        assertEquals(
            LocalRulesError.INVALID_ALLOWED_PACKAGES,
            LocalRules(allowedPackages = setOf("  ")).validationError(),
        )
        assertEquals(
            LocalRulesError.INVALID_ALLOWED_PACKAGES,
            LocalRules(allowedPackages = setOf("com.example kids")).validationError(),
        )
        assertEquals(
            LocalRulesError.INVALID_ALLOWED_PACKAGES,
            LocalRules(allowedPackages = setOf("x".repeat(LocalRules.MAX_PACKAGE_NAME_LENGTH + 1)))
                .validationError(),
        )
    }

    @Test
    fun parentDefaultsUseTheUnlimitedAllSentinelAndExpandPerRole() {
        val parent = LocalRules.defaultsFor(MemberRole.PARENT)
        assertTrue(parent.allowsAllUnlimitedApps)
        assertTrue(parent.effectiveAllowedPackages.isEmpty())
        assertTrue(parent.effectiveStudyPackages.isEmpty())
        assertEquals(setOf(ALL_VALID_APP), parent.unlimitedPackages)
        assertEquals(LocalRulesError.NONE, parent.validationError())

        val child = LocalRules.defaultsFor(MemberRole.CHILD)
        assertFalse(child.allowsAllUnlimitedApps)
        assertEquals(setOf(ALL_VALID_APP), child.effectiveAllowedPackages)
        assertEquals(emptySet<String>(), child.unlimitedPackages)

        // Normalization collapses stale siblings and clears entertainment when unlimited-all wins.
        val normalized = parent.copy(
            allowedPackages = setOf("com.example.tv"),
            unlimitedPackages = setOf(ALL_VALID_APP, "com.example.extra"),
        ).normalized()
        assertEquals(setOf(ALL_VALID_APP), normalized.unlimitedPackages)
        assertTrue(normalized.allowedPackages.isEmpty())
        assertTrue(LocalRuleSets.from(normalized).rules().allowsAllUnlimitedApps)

        val installed = setOf("com.example.tv", "com.example.extra", "com.example.study", "com.xiaomi.kidspace")
        val withStudy = parent.copy(studyPackages = setOf("com.example.study"), studyEarnEnabled = true)
        assertEquals(setOf("com.example.tv", "com.example.extra"), withStudy.effectiveUnlimitedPackages(installed))
        assertTrue(withStudy.effectiveTimedPackages(installed).isEmpty())
        assertFalse(parent.hasManualTimedApps(installed))
        // Study-to-earn remains timed even when every other app is unlimited.
        assertTrue(withStudy.hasManualTimedApps(installed))
        assertEquals(
            setOf("com.example.tv", "com.example.extra", "com.example.study"),
            withStudy.sessionVisiblePackages(installed),
        )
        // An app in the explicit unlimited set still loses to study.
        val overlapping = parent.copy(studyPackages = setOf("com.example.tv"))
        assertEquals(setOf("com.example.extra", "com.example.study"), overlapping.effectiveUnlimitedPackages(installed))
    }
}
