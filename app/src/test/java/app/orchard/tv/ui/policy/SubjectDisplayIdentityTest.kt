package app.orchard.tv.ui.policy

import com.planyourtv.policy.CloudMember
import com.planyourtv.policy.FamilyMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** CLOUD and LOCAL are independent rosters; a surface may only read the active mode's side. */
class SubjectDisplayIdentityTest {
    private val local = FamilyMember(
        familyId = "local-family",
        userId = "local-child",
        displayName = "本地孩子",
        createdAt = 1L,
        updatedAt = 2L,
    )
    private val cloud = CloudMember(memberId = 9L, name = "云端孩子", isChild = true)

    @Test
    fun cloudModeNeverShowsALocalMember() {
        val identity = resolveSubjectDisplayIdentity(
            cloudMode = true,
            cloud = null,
            local = local,
        )

        assertNull(identity.cloud)
        assertNull(identity.local)
    }

    @Test
    fun cloudModeShowsTheCloudMember() {
        val identity = resolveSubjectDisplayIdentity(
            cloudMode = true,
            cloud = cloud,
            local = local,
        )

        assertEquals(cloud, identity.cloud)
        assertNull(identity.local)
    }

    @Test
    fun localModeNeverShowsACloudMember() {
        val identity = resolveSubjectDisplayIdentity(
            cloudMode = false,
            cloud = cloud,
            local = local,
        )

        assertNull(identity.cloud)
        assertEquals(local, identity.local)
    }
}